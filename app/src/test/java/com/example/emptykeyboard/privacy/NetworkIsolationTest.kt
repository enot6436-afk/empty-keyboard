package com.example.emptykeyboard.privacy

import com.example.emptykeyboard.SourceScan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * P4: в обычном пути ввода нет сетевого кода.
 *
 * Сеть приложению нужна только для генерации обоев и ответа на сообщение;
 * оба места явные. Любой новый сетевой вызов в клавиатуре или подсказках
 * обязан уронить этот тест, а не пройти незаметно.
 */
class NetworkIsolationTest {

    /** Обычный путь ввода: сервис, ввод, подсказки, свайп, буфер, обучение. */
    private val inputPath = listOf(
        "EmptyKeyboardService.kt",
        "InputActions.kt",
        "KeyboardTouchHandler.kt",
        "KeyGestures.kt",
        "SwipeType.kt",
        "SuggestionEngine.kt",
        "SuggestionPipeline.kt",
        "SuggestionDebugPanel.kt",
        "InputContext.kt",
        "SensitiveInput.kt",
        "WordDictionary.kt",
        "NeuralReranker.kt",
        "UserModel.kt",
        "ClipboardHistory.kt",
        "ClipboardPanel.kt",
        "VoiceInput.kt"
    )

    /** Единственные компоненты, которым разрешена сеть. */
    private val networkAllowlist = setOf(
        "ImageProvider.kt",
        "ReplyProvider.kt"
    )

    private val networkPatterns = listOf(
        Regex("""import\s+java\.net\."""),
        Regex("""\bHttpURLConnection\b"""),
        Regex("""\bopenConnection\s*\("""),
        Regex("""\bURL\s*\("""),
        Regex("""\b(?:OkHttpClient|okhttp3|HttpClient|DownloadManager|WebView|Firebase)\b""")
    )

    @Test
    fun everyInputPathFileExists() {
        for (name in inputPath) {
            assertTrue("нет файла пути ввода: $name", File(SourceScan.root, name).isFile)
        }
    }

    @Test
    fun inputPathHasNoNetworkCode() {
        for (name in inputPath) {
            val source = SourceScan.source(name)
            for (pattern in networkPatterns) {
                assertFalse(
                    "$name не должен содержать сетевой код: ${pattern.pattern}",
                    pattern.containsMatchIn(source)
                )
            }
        }
    }

    @Test
    fun networkCodeExistsOnlyInExplicitComponents() {
        val filesWithNetwork = SourceScan.files()
            .filter { file ->
                val source = file.readText()
                networkPatterns.any { it.containsMatchIn(source) }
            }
            .map { it.name }
            .toSet()
        assertEquals(
            "сеть разрешена только генерации обоев и провайдеру ответа",
            networkAllowlist,
            filesWithNetwork
        )
    }

    @Test
    fun inputPathHasNoWebOrDownloadManagers() {
        for (name in inputPath) {
            val source = SourceScan.source(name)
            for (banned in listOf("android.webkit", "DownloadManager", "SSLContext", "ServerSocket")) {
                assertFalse("$name не должен использовать $banned", source.contains(banned))
            }
        }
    }
}
