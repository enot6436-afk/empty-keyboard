package com.example.emptykeyboard.privacy

import com.example.emptykeyboard.SourceScan
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P4/BK-03: пользовательский текст и Throwable не попадают в Logcat.
 *
 * Тест статический: он читает те же `.kt`, что собираются в APK, находит
 * каждый вызов `Log.*` и `Diag.*` (вне комментариев) и проверяет аргументы.
 * Строковые литералы без подстановок безопасны — важны только переменные и
 * `$`-подстановки, по имени похожие на пользовательские данные/метаданные.
 */
class PrivacyLogTest {

    private val sensitiveIdentifiers =
        "text|word|token|prefix|context|composing|label|original|replacement|cursor|clip|password|secret|message"
    // Метаданные: ловим только явно перечисленные идентификаторы/формы.
    // `name` намеренно не ловим общим правилом: это ловит безопасный `t.javaClass.name`
    // в Diag.kt. Вместо этого ловим конкретные `file.name` / `asset.name`.
    private val metadataIdentifiers =
        "uri|path|url|json|id|assetName"

    /** Подстановки и склейки, через которые в лог может попасть значение. */
    private val riskyArguments = listOf(
        // $text, ${text}, $uri, ${uri}
        Regex("""\$\{?\s*(?:$sensitiveIdentifiers|$metadataIdentifiers)\b"""),
        // ${spec.label}, ${state.text}, ${file.name}, ${asset.name}
        Regex("""\$\{[^}]*\b(?:$sensitiveIdentifiers|$metadataIdentifiers)\b[^}]*\}"""),
        Regex("""\$\{[^}]*\b(?:file|asset)\.name\b[^}]*\}"""),
        // "..." + text, "..." + uri
        Regex("""\+\s*(?:$sensitiveIdentifiers|$metadataIdentifiers)\b"""),
        // "..." + spec.label, "..." + uri (но не t.javaClass.name)
        Regex("""\+\s*[A-Za-z_][\w.]*\b(?:$sensitiveIdentifiers|$metadataIdentifiers)\b"""),
        Regex("""\+\s*[A-Za-z_][\w.]*\b(?:file|asset)\.name\b""")
    )

    @Test
    fun noSensitiveValuesInAnyLogCall() {
        val leaks = mutableListOf<String>()
        for (file in SourceScan.files()) {
            val source = file.readText()
            for (call in SourceScan.logCalls(source, includeDiag = true)) {
                for (pattern in riskyArguments) {
                    val match = pattern.find(call.text) ?: continue
                    leaks.add(
                        "${file.name}:${call.line}: ${match.value.trim()} в ${call.kind}.${call.level}: ${oneLine(call.text)}"
                    )
                }
            }
        }
        assertTrue(
            "В логах найдены пользовательские данные/метаданные в строковой интерполяции/склейке:\n" +
                leaks.joinToString("\n"),
            leaks.isEmpty()
        )
    }

    @Test
    fun noRawThrowablePassedToDirectLogCalls() {
        val violations = mutableListOf<String>()
        for (file in SourceScan.files()) {
            val source = file.readText()
            for (call in SourceScan.logCalls(source, includeDiag = false)) {
                if (call.args.size < 3) continue
                val third = call.args[2].trim()
                if (isStringLiteral(third) || third == "null") continue
                violations.add(
                    "${file.name}:${call.line}: прямой Log.${call.level} получает Throwable/не-литерал третьим аргументом " +
                        "(${oneLine(third)}). Разрешён только Diag.e(tag, event, t): ${oneLine(call.text)}"
                )
            }
        }
        assertTrue(
            "Прямой Log.* не должен получать Throwable: его toString()/message может утечь в Logcat.\n" +
                violations.joinToString("\n"),
            violations.isEmpty()
        )
    }

    @Test
    fun diagErrorThrowableArgumentIsAllowedOnlyAsDedicatedParameter() {
        // Отрицательный/охранный тест: Diag.e(tag,event,t[,fields...]) — безопасная форма.
        // Проверяем, что такие вызовы есть (текущий инвариант проекта) и что они
        // не считаются утечкой строкового текста.
        val diagCalls = mutableListOf<SourceScan.LogCall>()
        for (file in SourceScan.files()) {
            val source = file.readText()
            diagCalls += SourceScan.logCalls(source, includeDiag = true).filter { it.kind == "Diag" }
        }
        assertTrue("Ожидались вызовы Diag.* в продакшен-коде", diagCalls.isNotEmpty())
        // Убеждаемся, что наш сканер видит Diag.e с Throwable-аргументом и это не приводит
        // к ложному срабатыванию по message (проверка выше). Здесь просто фиксируем формат.
        val throwableDiagE = diagCalls.filter { call ->
            call.level == "e" && call.args.size >= 3 && !isStringLiteral(call.args[2].trim()) && call.args[2].trim() != "null"
        }
        assertTrue(
            "Ожидались безопасные Diag.e(tag, event, t, ...) вызовы; если формат изменился, обнови тест осознанно",
            throwableDiagE.isNotEmpty()
        )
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
        val violations = mutableListOf<String>()
        for (file in SourceScan.files()) {
            val source = file.readText()
            for (call in SourceScan.logCalls(source, includeDiag = true)) {
                if (Regex("""\.(message|localizedMessage)\b""").containsMatchIn(call.text)) {
                    violations.add(
                        "${file.name}:${call.line}: message исключения может содержать введённый текст: ${oneLine(call.text)}"
                    )
                }
                if (call.kind == "Log" && call.args.size >= 3) {
                    val third = call.args[2].trim()
                    if (!isStringLiteral(third) && third != "null") {
                        violations.add(
                            "${file.name}:${call.line}: прямой Log.${call.level} передаёт Throwable объектом: ${oneLine(call.text)}"
                        )
                    }
                }
            }
        }
        assertTrue(
            "Лог-вызовы не должны печатать Throwable.message и не должны передавать Throwable в прямой Log.*:\n" +
                violations.joinToString("\n"),
            violations.isEmpty()
        )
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

    private fun isStringLiteral(arg: String): Boolean {
        val t = arg.trim()
        return (t.startsWith("\"") && t.endsWith("\"")) || (t.startsWith("\"\"\"") && t.endsWith("\"\"\""))
    }

    private fun oneLine(text: String): String = text.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
}
