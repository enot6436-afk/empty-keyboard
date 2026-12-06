package com.example.emptykeyboard

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Гигиена диагностики (P1/BK-03): пользовательский текст и Throwable не должны
 * попадать в Logcat мимо Diag.
 *
 * Тест статически сканирует исходники. Он не заменяет ручную проверку,
 * но ловит случайный возврат `Log.d(...)`, передачу Throwable в Log.* и
 * интерполяцию пользовательских значений в строках логирования.
 */
class LogHygieneTest {

    private val root = File("src/main/java/com/example/emptykeyboard")

    /** Единственный разрешённый сток прямых Log.* — реализация Diag. */
    private val allowedLogFiles = mapOf(
        "Diag.kt" to "сток логов: Diag — единственная обёртка над android.util.Log"
    )

    private val sensitiveTokens = listOf(
        "text", "word", "token", "prefix", "context", "composing",
        "label", "original", "replacement", "cursor", "clip", "password",
        "secret", "key", "message"
    )

    private val sensitiveLogPatterns = sensitiveTokens.flatMap { token ->
        listOf(
            Regex("""$token\s*=\s*\$"""),
            Regex("""\$\{[^}]*\b$token\b[^}]*\}"""),
            Regex(""""\s*\+\s*$token\b"""),
            Regex(""""\s*\+\s*[A-Za-z_][\w.]*\b$token\b""")
        )
    } + listOf(
        Regex("""commit\s*"\s*\+\s*text\b"""),
        Regex("""suggestion\.text"""),
        Regex("""spec\.label""", RegexOption.LITERAL)
    )

    @Test
    fun prodSourcesDoNotUseAndroidLogDirectlyOutsideAllowlist() {
        val violations = mutableListOf<String>()
        for (file in SourceScan.files()) {
            val name = file.name
            val source = SourceScan.stripComments(file.readText())
            val usesImport = source.contains("android.util.Log")
            val calls = SourceScan.logCalls(source, includeDiag = false)
            if (!usesImport && calls.isEmpty()) continue
            val reason = allowedLogFiles[name]
            if (reason != null) continue
            if (usesImport) {
                violations.add("$name: прямой import android.util.Log вне allowlist")
            }
            for (call in calls) {
                violations.add("$name:${call.line}: прямой Log.${call.level} вне allowlist: ${oneLine(call.text)}")
            }
        }
        assertTrue(
            "Прямой android.util.Log/Log.* запрещён вне allowlist (${allowedLogFiles.keys}). " +
                "Используй Diag.*.\n" + violations.joinToString("\n"),
            violations.isEmpty()
        )
    }

    @Test
    fun directLogCallsDoNotPassThrowableOutsideAllowlist() {
        val violations = mutableListOf<String>()
        for (file in SourceScan.files()) {
            val name = file.name
            if (allowedLogFiles.containsKey(name)) continue
            val source = file.readText()
            for (call in SourceScan.logCalls(source, includeDiag = false)) {
                if (call.args.size < 3) continue
                val third = call.args[2].trim()
                if (isStringLiteral(third) || third == "null") continue
                violations.add(
                    "$name:${call.line}: прямой Log.${call.level} передаёт Throwable/не-литерал третьим аргументом " +
                        "(${oneLine(third)}). Разрешена только безопасная форма Diag.e(tag,event,t): ${oneLine(call.text)}"
                )
            }
        }
        assertTrue(
            "Прямой Log.* с Throwable запрещён: Throwable.toString() может содержать message. " +
                "Используй Diag.e(tag, event, t).\n" + violations.joinToString("\n"),
            violations.isEmpty()
        )
    }

    @Test
    fun logCallsDoNotInterpolateSensitiveValues() {
        val violations = mutableListOf<String>()
        for (file in SourceScan.files()) {
            val source = file.readText()
            for (call in SourceScan.logCalls(source, includeDiag = true)) {
                for (pattern in sensitiveLogPatterns) {
                    val match = pattern.find(call.text) ?: continue
                    violations.add(
                        "${file.name}:${call.line}: подозрительная подстановка пользовательских данных " +
                            "(${match.value.trim()}) в ${call.kind}.${call.level}: ${oneLine(call.text)}"
                    )
                }
            }
        }
        assertTrue(
            "Вызовы Log.*/Diag.* не должны интерполировать/склеивать пользовательский текст. " +
                "Передавай только имена событий и безопасные поля (числа/флаги/enum/len/size).\n" +
                violations.joinToString("\n"),
            violations.isEmpty()
        )
    }

    @Test
    fun diagApiDoesNotExposeUserTextParams() {
        val source = File(root, "Diag.kt").readText()
        // Параметры, по имени похожие на пользовательские данные, запрещены.
        val paramNames = Regex("""\b([a-zA-Z]+)\s*:\s*String\b""").findAll(source)
            .map { it.groupValues[1] }
            .filter { it != "tag" && it != "event" && it != "k" }
            .toList()
        val bad = paramNames.filter { name ->
            sensitiveTokens.any { token -> name.equals(token, ignoreCase = true) }
        }
        assertTrue("Diag.kt не должен принимать пользовательский текст: $bad", bad.isEmpty())
        // Диаг не должен логировать message исключения.
        assertFalse("Diag.kt не должен логировать t.message", source.contains("t.message"))
        assertFalse("Diag.kt не должен логировать throwable.message", source.contains("throwable.message"))
    }

    @Test
    fun diagDoesNotLogThrowableMessage() {
        val source = File(root, "Diag.kt").readText()
        assertFalse(source.contains(".message"))
        assertFalse(source.contains("localizedMessage"))
    }

    @Test
    fun proguardStripsDebugAndInfoLogs() {
        val rules = File("proguard-rules.pro").readText()
        assertTrue("R8 должен вырезать Log.v", rules.contains("public static int v(...);"))
        assertTrue("R8 должен вырезать Log.d", rules.contains("public static int d(...);"))
        assertTrue("R8 должен вырезать Log.i", rules.contains("public static int i(...);"))
        assertFalse("R8 не должен вырезать Log.e", rules.contains("public static int e(...);"))
        assertFalse("R8 не должен вырезать Log.w", rules.contains("public static int w(...);"))
    }

    private fun isStringLiteral(arg: String): Boolean {
        val t = arg.trim()
        return (t.startsWith("\"") && t.endsWith("\"")) || (t.startsWith("\"\"\"") && t.endsWith("\"\"\""))
    }

    private fun oneLine(text: String): String = text.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
}
