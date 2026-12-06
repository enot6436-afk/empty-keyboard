package com.example.emptykeyboard

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Гигиена диагностики (P1): пользовательский текст не должен попадать в Logcat.
 *
 * Тест статически сканирует исходники. Он не заменяет ручную проверку,
 * но ловит случайный возврат `Log.d("commit " + text)` и подобные утечки.
 */
class LogHygieneTest {

    private val root = File("src/main/java/com/example/emptykeyboard")
    private val p1Files = listOf(
        "InputActions.kt",
        "KeyboardTouchHandler.kt",
        "SuggestionPipeline.kt",
        "EmptyKeyboardService.kt",
        "Diag.kt"
    )

    private val sensitiveTokens = listOf(
        "text", "word", "token", "prefix", "context", "composing",
        "label", "original", "replacement", "cursor", "clip", "password",
        "secret", "key", "message"
    )

    private val allowedFiles = setOf("Diag.kt")

    @Test
    fun p1FilesDoNotUseAndroidLogDirectly() {
        for (name in p1Files) {
            if (name in allowedFiles) continue
            val source = File(root, name).readText()
            assertFalse(
                "$name не должен использовать android.util.Log напрямую",
                source.contains("android.util.Log") || Regex("""\bLog\.[vdiwe]\(""").containsMatchIn(source)
            )
        }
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
    fun p1LogsDoNotContainSensitiveInterpolation() {
        // Ловим паттерны вида Diag.d(... "prefix=$prefix" ...) и "text=" + text
        val badPatterns = listOf(
            Regex("""prefix\s*=\s*\$"""),
            Regex("""context\s*=\s*\$"""),
            Regex("""word\s*=\s*\$"""),
            Regex("""text\s*=\s*\$"""),
            Regex("""token\s*=\s*\$"""),
            Regex("""label\s*=\s*\$"""),
            Regex("""original\s*=\s*\$"""),
            Regex("""replacement\s*=\s*\$"""),
            Regex("""composing\s*=\s*\$"""),
            Regex("""cursor\s*=\s*\$"""),
            Regex("""password\s*=\s*\$"""),
            Regex("""commit\s*"\s*\+\s*text\b"""),
            Regex("""suggestion\.text"""),
            Regex("""spec\.label""", RegexOption.LITERAL)
        )
        for (name in p1Files) {
            if (name in allowedFiles) continue
            val source = File(root, name).readText()
            for (pattern in badPatterns) {
                assertFalse(
                    "$name содержит подозрительный лог-паттерн: ${pattern.pattern}",
                    pattern.containsMatchIn(source)
                )
            }
        }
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
}
