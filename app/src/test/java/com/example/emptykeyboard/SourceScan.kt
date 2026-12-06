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

    fun files(): List<File> = root.walkTopDown()
        .filter { it.isFile && it.extension == "kt" }
        .sortedBy { it.relativeTo(root).invariantSeparatorsPath }
        .toList()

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

    /**
     * Убирает комментарии, сохраняя длину текста и переводы строк.
     * Содержимое строковых и char-литералов не трогается.
     */
    fun stripComments(source: String): String {
        val out = StringBuilder(source.length)
        var i = 0
        var mode = NORMAL
        while (i < source.length) {
            val c = source[i]
            when (mode) {
                NORMAL -> when {
                    c == '/' && i + 1 < source.length && source[i + 1] == '/' -> {
                        out.append(' ').append(' ')
                        mode = LINE_COMMENT
                        i += 2
                        continue
                    }
                    c == '/' && i + 1 < source.length && source[i + 1] == '*' -> {
                        out.append(' ').append(' ')
                        mode = BLOCK_COMMENT
                        i += 2
                        continue
                    }
                    c == '"' && i + 2 < source.length && source[i + 1] == '"' && source[i + 2] == '"' -> {
                        out.append("\"\"\"")
                        mode = RAW_STRING
                        i += 3
                        continue
                    }
                    c == '"' -> {
                        out.append(c)
                        mode = STRING
                        i++
                        continue
                    }
                    c == '\'' -> {
                        out.append(c)
                        mode = CHAR
                        i++
                        continue
                    }
                    else -> out.append(c)
                }
                LINE_COMMENT -> {
                    if (c == '\n') {
                        out.append(c)
                        mode = NORMAL
                    } else {
                        out.append(' ')
                    }
                }
                BLOCK_COMMENT -> {
                    if (c == '*' && i + 1 < source.length && source[i + 1] == '/') {
                        out.append(' ').append(' ')
                        mode = NORMAL
                        i += 2
                        continue
                    }
                    out.append(if (c == '\n') '\n' else ' ')
                }
                STRING -> {
                    out.append(c)
                    when (c) {
                        '\\' -> {
                            if (i + 1 < source.length) {
                                out.append(source[i + 1])
                                i += 2
                                continue
                            }
                        }
                        '"' -> mode = NORMAL
                        '\n' -> mode = NORMAL
                    }
                }
                RAW_STRING -> {
                    out.append(c)
                    if (c == '"' && i + 2 < source.length && source[i + 1] == '"' && source[i + 2] == '"') {
                        out.append("\"\"")
                        mode = NORMAL
                        i += 3
                        continue
                    }
                }
                CHAR -> {
                    out.append(c)
                    when (c) {
                        '\\' -> {
                            if (i + 1 < source.length) {
                                out.append(source[i + 1])
                                i += 2
                                continue
                            }
                        }
                        '\'', '\n' -> mode = NORMAL
                    }
                }
            }
            i++
        }
        return out.toString()
    }

    data class LogCall(
        val kind: String,
        val level: String,
        val line: Int,
        val text: String,
        val args: List<String>
    )

    /** Все вызовы `Log.*` и `Diag.*` в очищенном от комментариев исходнике. */
    fun logCalls(source: String, includeDiag: Boolean = true): List<LogCall> {
        val cleaned = stripComments(source)
        val pattern = if (includeDiag) {
            Regex("""\b(Log|Diag)\.([vdiwe])\s*\(""")
        } else {
            Regex("""\b(Log)\.([vdiwe])\s*\(""")
        }
        val calls = mutableListOf<LogCall>()
        for (match in pattern.findAll(cleaned)) {
            val open = cleaned.indexOf('(', match.range.first)
            if (open < 0) continue
            val close = matchingParen(cleaned, open)
            val text = cleaned.substring(match.range.first, (close + 1).coerceAtMost(cleaned.length))
            val argsText = cleaned.substring(open + 1, close)
            calls.add(
                LogCall(
                    kind = match.groupValues[1],
                    level = match.groupValues[2],
                    line = lineNumber(cleaned, match.range.first),
                    text = text,
                    args = splitTopLevelArgs(argsText)
                )
            )
        }
        return calls
    }

    /** Индекс парной `)` для `(`, с пропуском строковых/char-литералов. */
    fun matchingParen(source: String, open: Int): Int {
        var depth = 0
        var i = open
        var mode = NORMAL
        while (i < source.length) {
            val c = source[i]
            when (mode) {
                NORMAL -> when {
                    c == '"' && i + 2 < source.length && source[i + 1] == '"' && source[i + 2] == '"' -> {
                        mode = RAW_STRING
                        i += 2
                    }
                    c == '"' -> mode = STRING
                    c == '\'' -> mode = CHAR
                    c == '(' -> depth++
                    c == ')' -> {
                        depth--
                        if (depth == 0) return i
                    }
                }
                STRING -> when (c) {
                    '\\' -> i++
                    '"', '\n' -> mode = NORMAL
                }
                RAW_STRING ->
                    if (c == '"' && i + 2 < source.length && source[i + 1] == '"' && source[i + 2] == '"') {
                        mode = NORMAL
                        i += 2
                    }
                CHAR -> when (c) {
                    '\\' -> i++
                    '\'', '\n' -> mode = NORMAL
                }
                LINE_COMMENT, BLOCK_COMMENT -> Unit
            }
            i++
        }
        return source.length - 1
    }

    fun splitTopLevelArgs(argsText: String): List<String> {
        val args = mutableListOf<String>()
        val current = StringBuilder()
        var parenDepth = 0
        var braceDepth = 0
        var bracketDepth = 0
        var i = 0
        var mode = NORMAL
        while (i < argsText.length) {
            val c = argsText[i]
            when (mode) {
                NORMAL -> when {
                    c == '"' && i + 2 < argsText.length && argsText[i + 1] == '"' && argsText[i + 2] == '"' -> {
                        current.append("\"\"\"")
                        mode = RAW_STRING
                        i += 3
                        continue
                    }
                    c == '"' -> {
                        current.append(c)
                        mode = STRING
                    }
                    c == '\'' -> {
                        current.append(c)
                        mode = CHAR
                    }
                    c == '(' -> {
                        parenDepth++
                        current.append(c)
                    }
                    c == ')' -> {
                        parenDepth--
                        current.append(c)
                    }
                    c == '{' -> {
                        braceDepth++
                        current.append(c)
                    }
                    c == '}' -> {
                        braceDepth--
                        current.append(c)
                    }
                    c == '[' -> {
                        bracketDepth++
                        current.append(c)
                    }
                    c == ']' -> {
                        bracketDepth--
                        current.append(c)
                    }
                    c == ',' && parenDepth == 0 && braceDepth == 0 && bracketDepth == 0 -> {
                        args.add(current.toString().trim())
                        current.setLength(0)
                    }
                    else -> current.append(c)
                }
                STRING -> {
                    current.append(c)
                    when (c) {
                        '\\' -> {
                            if (i + 1 < argsText.length) {
                                current.append(argsText[i + 1])
                                i += 2
                                continue
                            }
                        }
                        '"', '\n' -> mode = NORMAL
                    }
                }
                RAW_STRING -> {
                    current.append(c)
                    if (c == '"' && i + 2 < argsText.length && argsText[i + 1] == '"' && argsText[i + 2] == '"') {
                        current.append("\"\"")
                        mode = NORMAL
                        i += 3
                        continue
                    }
                }
                CHAR -> {
                    current.append(c)
                    when (c) {
                        '\\' -> {
                            if (i + 1 < argsText.length) {
                                current.append(argsText[i + 1])
                                i += 2
                                continue
                            }
                        }
                        '\'', '\n' -> mode = NORMAL
                    }
                }
                LINE_COMMENT, BLOCK_COMMENT -> Unit
            }
            i++
        }
        val tail = current.toString().trim()
        if (tail.isNotEmpty()) args.add(tail)
        return args
    }

    fun lineNumber(source: String, index: Int): Int {
        var line = 1
        var i = 0
        val limit = index.coerceAtMost(source.length)
        while (i < limit) {
            if (source[i] == '\n') line++
            i++
        }
        return line
    }

    private const val NORMAL = 0
    private const val LINE_COMMENT = 1
    private const val BLOCK_COMMENT = 2
    private const val STRING = 3
    private const val RAW_STRING = 4
    private const val CHAR = 5
}
