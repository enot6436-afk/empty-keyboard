package com.example.emptykeyboard.privacy

import com.example.emptykeyboard.SourceScan
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * BK-14.4: до первой записи пользователь должен видеть, что при отсутствии
 * офлайнового движка системный распознаватель может отправить аудио в сеть.
 *
 * Тест статический: он читает те же строки и исходники, что попадают в APK,
 * и не требует микрофона или реальной записи.
 */
class VoiceNetworkDisclosureBk144Test {

    private val stringsXml: String by lazy {
        val file = repoFile("app/src/main/res/values/strings.xml")
            ?: error("не найден strings.xml")
        file.readText()
    }

    @Test
    fun micPermissionMessageDisclosesOfflinePreferenceAndPossibleNetwork() {
        val message = stringValue("mic_permission_message").lowercase()
        assertTrue(
            "экран разрешения микрофона должен обещать офлайн-режим: $message",
            message.contains("офлайн")
        )
        assertTrue(
            "экран разрешения микрофона должен называть возможную передачу аудио в сеть: $message",
            message.contains("интернет") || message.contains("сеть")
        )
        assertTrue(
            "экран разрешения микрофона должен назвать системный распознаватель: $message",
            message.contains("системн")
        )
    }

    @Test
    fun firstOnlineRecordingRequiresOneTimeNotice() {
        val start = SourceScan.functionBody("VoiceInput.kt", "start")
            ?: error("нет функции start()")
        assertTrue(
            "start() должен различать онлайн-режим",
            start.contains("currentMode == VoiceRecognition.Mode.ONLINE")
        )
        assertTrue(
            "start() должен спрашивать однократное подтверждение",
            start.contains("onlineNoticeAccepted()")
        )
        val noticeAt = start.indexOf("showOnlineNotice()")
        val listenAt = start.indexOf("startListening(buildIntent())")
        assertTrue("start() должен показывать предупреждение", noticeAt >= 0)
        assertTrue(
            "предупреждение должно показываться до startListening()",
            listenAt >= 0 && noticeAt < listenAt
        )

        val retry = SourceScan.functionBody("VoiceInput.kt", "retryOnline")
            ?: error("нет функции retryOnline()")
        assertTrue(
            "переход с офлайна на онлайн тоже должен спрашивать подтверждение",
            retry.contains("onlineNoticeAccepted()")
        )

        assertTrue(
            "флаг подтверждения должен храниться в настройках",
            SourceScan.source("KeyboardTypes.kt").contains("PREF_VOICE_ONLINE_NOTICE_ACCEPTED")
        )
        val notice = stringValue("voice_online_notice").lowercase()
        assertTrue("предупреждение должно говорить об офлайне: $notice", notice.contains("офлайн"))
        assertTrue(
            "предупреждение должно говорить о возможной сети: $notice",
            notice.contains("интернет") || notice.contains("сеть")
        )
    }

    @Test
    fun voiceInputStillHasNoDirectNetworkCode() {
        val source = SourceScan.source("VoiceInput.kt")
        val patterns = listOf(
            Regex("""import\s+java\.net\."""),
            Regex("""\bHttpURLConnection\b"""),
            Regex("""\bopenConnection\s*\("""),
            Regex("""\bURL\s*\("""),
            Regex("""\b(?:OkHttpClient|okhttp3|HttpClient|DownloadManager|WebView|Firebase)\b""")
        )
        for (pattern in patterns) {
            assertFalse(
                "VoiceInput.kt не должен содержать прямой сетевой код: ${pattern.pattern}",
                pattern.containsMatchIn(source)
            )
        }
    }

    @Test
    fun publicDocsAndSecurityNameSystemRecognizerAsPossibleNetworkChannel() {
        val readme = repoFile("README.md")?.readText()
            ?: error("не найден README.md")
        val architecture = repoFile("ARCHITECTURE.md")?.readText()
            ?: error("не найден ARCHITECTURE.md")

        val privacy = section(readme, "### Приватность").lowercase()
        assertTrue(
            "раздел приватности README должен назвать системный распознаватель: $privacy",
            privacy.contains("системн") || privacy.contains("speechrecognizer")
        )
        assertTrue(
            "раздел приватности README должен предупредить о возможной передаче аудио в сеть: $privacy",
            privacy.contains("аудио") &&
                (privacy.contains("интернет") || privacy.contains("сеть"))
        )

        val voice = section(architecture, "## Голосовой ввод").lowercase()
        assertTrue(
            "раздел голосового ввода ARCHITECTURE должен назвать системный распознаватель: $voice",
            voice.contains("системн") || voice.contains("speechrecognizer")
        )
        assertTrue(
            "раздел голосового ввода ARCHITECTURE должен предупредить о сети: $voice",
            voice.contains("сеть") || voice.contains("интернет")
        )

        // docs/ai — локальные рабочие документы и не входят в публичный
        // репозиторий; в CI этого файла нет, поэтому проверяем его, только
        // если он есть в рабочем дереве.
        val security = repoFile("docs/ai/SECURITY.md")?.readText() ?: return
        val network = section(security, "## 6. Сеть").lowercase()
        assertTrue(
            "SECURITY должен прямо назвать системный распознаватель каналом сети: $network",
            network.contains("системн") || network.contains("speechrecognizer")
        )
        assertTrue(
            "SECURITY должен отделить системный сервис от сетевого кода приложения: $network",
            network.contains("системн") || network.contains("speechrecognizer")
        )
    }

    private fun stringValue(name: String): String {
        val match = Regex(
            """<string\s+name="$name"[^>]*>(.*?)</string>""",
            setOf(RegexOption.DOT_MATCHES_ALL)
        ).find(stringsXml) ?: error("нет строки $name")
        return match.groupValues[1]
    }

    private fun section(text: String, heading: String): String {
        val start = text.indexOf(heading)
        if (start < 0) return ""
        val next = text.indexOf("\n## ", start + heading.length)
        return if (next < 0) text.substring(start) else text.substring(start, next)
    }

    private fun repoFile(path: String): File? = listOf(
        File(path),
        File("../$path"),
        File("../../$path")
    ).firstOrNull { it.isFile }
}
