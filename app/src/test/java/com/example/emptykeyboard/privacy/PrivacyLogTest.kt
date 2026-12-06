package com.example.emptykeyboard.privacy

import com.example.emptykeyboard.SourceScan
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P4: пользовательский текст не попадает в Logcat.
 *
 * Тест статический: он читает те же `.kt`, что собираются в APK, находит
 * каждый вызов `Log.*` и проверяет аргументы. Строковые литералы без
 * подстановок безопасны — важны только переменные и `$`-подстановки, по
 * имени похожие на пользовательские данные.
 */
class PrivacyLogTest {

    private val identifier =
        "(?:text|word|token|prefix|context|composing|label|original|replacement|cursor|clip|password|secret|message)"

    /** Подстановки и склейки, через которые в лог может попасть значение. */
    private val riskyArguments = listOf(
        // $label, ${label}
        Regex("""\$\{?\s*$identifier\b"""),
        // ${spec.label}, ${state.text}
        Regex("""\$\{[^}]*\b$identifier\b[^}]*\}"""),
        // "..." + label, "..." + spec.label
        Regex("""\+\s*$identifier\b"""),
        Regex("""\+\s*[A-Za-z_][\w.]*\b$identifier\b""")
    )

    /** Файлы, которые P1 обязал писать только через `Diag`. */
    private val diagOnlyFiles = listOf(
        "EmptyKeyboardService.kt",
        "InputActions.kt",
        "KeyboardTouchHandler.kt",
        "SuggestionPipeline.kt"
    )

    @Test
    fun noSensitiveValuesInAnyLogCall() {
        val leaks = mutableListOf<String>()
        for (file in SourceScan.files()) {
            val source = file.readText()
            for (call in logCalls(source)) {
                for (pattern in riskyArguments) {
                    val match = pattern.find(call) ?: continue
                    leaks.add("${file.name}: ${match.value.trim()} в вызове ${call.take(90)}")
                }
            }
        }
        assertTrue("в логах найдены пользовательские данные:\n" + leaks.joinToString("\n"), leaks.isEmpty())
    }

    @Test
    fun inputsPathUsesDiagInsteadOfAndroidLog() {
        for (name in diagOnlyFiles) {
            val source = SourceScan.source(name)
            assertFalse(
                "$name должен писать диагностику только через Diag",
                source.contains("android.util.Log") ||
                    Regex("""\bLog\.[vdiwe]\s*\(""").containsMatchIn(source)
            )
        }
    }

    @Test
    fun diagReducesTextToLengthAndNeverLogsMessages() {
        val source = SourceScan.source("Diag.kt")
        assertTrue(
            "Diag обязан сводить CharSequence к длине, а не печатать текст",
            source.contains("is CharSequence -> \"len=\" + value.length")
        )
        assertTrue(
            "Diag обязан сводить коллекции к размеру",
            source.contains("is Collection<*> -> \"size=\" + value.size")
        )
        assertFalse("Diag не должен печатать message исключения", source.contains(".message"))
        assertFalse(source.contains("localizedMessage"))
    }

    @Test
    fun logCallsDoNotPrintThrowableMessages() {
        for (file in SourceScan.files()) {
            val source = file.readText()
            for (call in logCalls(source)) {
                assertFalse(
                    "${file.name}: message исключения может содержать введённый текст",
                    Regex("""\.(message|localizedMessage)\b""").containsMatchIn(call)
                )
            }
        }
    }

    @Test
    fun proguardStripsDebugAndInfoLogs() {
        val rules = java.io.File("proguard-rules.pro").readText()
        for (level in listOf("v", "d", "i")) {
            assertTrue("R8 должен вырезать Log.$level", rules.contains("public static int $level(...);"))
        }
        for (level in listOf("w", "e")) {
            assertFalse("R8 не должен вырезать Log.$level", rules.contains("public static int $level(...);"))
        }
    }

    /** Все аргументы вызовов `Log.*` без внешних скобок. */
    private fun logCalls(source: String): List<String> {
        val calls = mutableListOf<String>()
        for (match in Regex("""\bLog\.[vdiwe]\s*\(""").findAll(source)) {
            val open = source.indexOf('(', match.range.first)
            if (open < 0) continue
            calls.add(source.substring(open, matchingParen(source, open) + 1))
        }
        return calls
    }

    /** Парная `)` для `(`, с пропуском содержимого строковых литералов. */
    private fun matchingParen(source: String, open: Int): Int {
        var depth = 0
        var index = open
        var inString = false
        var escaped = false
        while (index < source.length) {
            val char = source[index]
            if (inString) {
                when {
                    escaped -> escaped = false
                    char == '\\' -> escaped = true
                    char == '"' -> inString = false
                }
            } else {
                when (char) {
                    '"' -> inString = true
                    '(' -> depth++
                    ')' -> {
                        depth--
                        if (depth == 0) return index
                    }
                }
            }
            index++
        }
        return source.length - 1
    }
}
