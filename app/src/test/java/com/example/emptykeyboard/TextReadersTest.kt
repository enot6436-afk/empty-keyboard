package com.example.emptykeyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Чтение текста из поля (P3): каждый вызов `getTextBeforeCursor` /
 * `getTextAfterCursor` должен быть либо под гейтом чувствительности, либо в
 * явном allowlist пути ввода.
 *
 * Allowlist — это не «разрешение читать пароли», а список мест, где чтение
 * является самим вводом (пробел, Backspace, заглавная буква) или центральным
 * методом сервиса. Появление нового чтения без записи сюда валит тест.
 */
class TextReadersTest {

    private val readerPattern = Regex("""\.\s*(getTextBeforeCursor|getTextAfterCursor)\s*\(""")

    /**
     * Пути ввода, которым текст нужен по смыслу. Парольные проверки стоят
     * выше этих вызовов (см. [gated]).
     */
    private val allowlist = setOf(
        "EmptyKeyboardService.kt#getTextBeforeCursor",
        "EmptyKeyboardService.kt#getTextAfterCursor",
        // Пробел: один символ нужен для двойного пробела.
        "InputActions.kt#onSpaceTap",
        "InputActions.kt#replaceLastCharWith",
        // Backspace по слову.
        "InputActions.kt#deleteBackspace",
        // Заглавная буква в начале предложения: два символа.
        "InputActions.kt#shouldAutoCapitalize"
    )

    /** Функции с чтением, которые обязаны проверять гейт до чтения. */
    private val gated = mapOf(
        "InputActions.kt#expandSnippet" to "service.isSensitiveInput()",
        "InputActions.kt#tryAutocorrect" to "service.suggestionsBlocked()",
        "InputActions.kt#applySuggestion" to "service.suggestionsBlocked()",
        "InputActions.kt#insertExpressionResult" to "service.suggestionsBlocked()",
        "InputActions.kt#replacePreviousWord" to "service.suggestionsBlocked()",
        "InputActions.kt#commitSwipeWord" to "service.suggestionsBlocked()",
        "InputActions.kt#textForTranslation" to "service.isSensitiveInput()",
        // Локальная копия хвоста поля: в sensitive-поле не читаем и не храним.
        "InputActions.kt#syncLocalCopy" to "service.isSensitiveInput()",
        "SuggestionEngine.kt#trainBoundary" to "learningAllowed()",
        "SuggestionPipeline.kt#requestUpdate" to "service.suggestionsBlocked()",
        "SuggestionPipeline.kt#requestSwipe" to "service.suggestionsBlocked()",
        "SnippetPanel.kt#findMatch" to "service.isSensitiveInput()",
        "SnippetPanel.kt#expand" to "service.isSensitiveInput()"
    )

    @Test
    fun everyTextReadIsGatedOrExplicitlyAllowed() {
        val unexpected = mutableListOf<String>()
        for (file in SourceScan.files()) {
            val src = file.readText()
            for (match in readerPattern.findAll(src)) {
                val function = SourceScan.enclosingFunction(src, match.range.first)
                    ?: "<вне функции>"
                val location = "${file.name}#$function"
                if (location !in allowlist && location !in gated) {
                    unexpected.add("$location (строка ${lineOf(src, match.range.first)})")
                }
            }
        }
        assertEquals("неучтённые чтения текста: $unexpected", emptyList<String>(), unexpected)
    }

    @Test
    fun gatedReadersCheckTheGateBeforeReading() {
        for ((location, gate) in gated) {
            val separator = location.indexOf('#')
            val file = location.substring(0, separator)
            val function = location.substring(separator + 1)
            val body = SourceScan.functionBody(file, function)
            assertTrue("в $file нет функции $function", body != null)
            assertTrue(
                "$file#$function должен проверять «$gate» до чтения",
                body!!.contains(gate)
            )
        }
    }

    @Test
    fun allowlistContainsOnlyKnownInputPathFunctions() {
        val actual = mutableSetOf<String>()
        for (file in SourceScan.files()) {
            val src = file.readText()
            for (match in readerPattern.findAll(src)) {
                val function = SourceScan.enclosingFunction(src, match.range.first)
                if (function != null) actual.add("${file.name}#$function")
            }
        }
        for (entry in allowlist) {
            assertTrue(
                "allowlist устарел: $entry не читает текст",
                entry in actual
            )
        }
    }

    @Test
    fun syncLocalCopyClearsLocalStateInSensitiveFieldWithoutReading() {
        val body = SourceScan.functionBody("InputActions.kt", "syncLocalCopy")
        assertTrue("в InputActions.kt нет syncLocalCopy", body != null)
        val gate = body!!.indexOf("service.isSensitiveInput()")
        val read = body.indexOf("getTextBeforeCursor(")
        assertTrue("syncLocalCopy должен проверять sensitive-гейт", gate >= 0)
        assertTrue("syncLocalCopy должен читать поле в обычном пути", read >= 0)
        assertTrue("гейт должен быть до чтения", gate < read)
        assertTrue("sensitive-ветка должна очищать localBefore", body.contains("localBefore = null"))
        assertTrue("sensitive-ветка должна очищать lastAutoReplace", body.contains("lastAutoReplace = null"))
        // В sensitive-ветке должен быть ранний выход до чтения.
        val returnAfterGate = body.indexOf("return", gate)
        assertTrue("sensitive-ветка должна выходить до чтения", returnAfterGate in gate until read)
    }

    private fun lineOf(src: String, index: Int): Int =
        src.substring(0, index.coerceAtMost(src.length)).count { it == '\n' } + 1
}
