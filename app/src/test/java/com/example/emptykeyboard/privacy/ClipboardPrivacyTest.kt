package com.example.emptykeyboard.privacy

import com.example.emptykeyboard.ClipboardHistory
import com.example.emptykeyboard.SourceScan
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P4: история буфера не сохраняет пароли, карты и одноразовые коды.
 *
 * Гейты проверяются в порядке выполнения: сначала поле и источник клипа,
 * только потом чтение текста. Отдельно закреплены чистые предикаты, чтобы
 * список пароль-менеджеров и распознавание карт/кодов не потерялись.
 */
class ClipboardPrivacyTest {

    @Test
    fun passwordAndManagerGatesRunBeforeClipIsRead() {
        assertGatesBeforeRead("captureCurrentClip")
        assertGatesBeforeRead("freshClipText")
    }

    @Test
    fun captureStartupUsesTheSameGatedPath() {
        val body = SourceScan.functionBody("ClipboardHistory.kt", "captureStartupClipIfNeeded")
            ?: error("нет captureStartupClipIfNeeded")
        assertTrue("стартовое чтение должно идти через общий гейт", body.contains("captureCurrentClip("))
    }

    @Test
    fun sensitiveClipIsDetectedBeforeTextIsRead() {
        val body = SourceScan.functionBody("ClipboardHistory.kt", "readClip")
            ?: error("нет readClip")
        val sensitive = body.indexOf("isSensitiveClip(clip)")
        val item = body.indexOf("clip.getItemAt(0)")
        val text = body.indexOf("coerceToText(")
        assertTrue("пометка sensitive должна проверяться", sensitive >= 0)
        assertTrue("элемент читается только после проверки пометки", item > sensitive)
        assertTrue("текст читается только после проверки пометки", text > sensitive)

        val check = SourceScan.functionBody("ClipboardHistory.kt", "isSensitiveClip")
            ?: error("нет isSensitiveClip")
        assertTrue(
            "чувствительный клип определяется системной пометкой",
            check.contains("EXTRA_IS_SENSITIVE")
        )
        assertTrue(check.contains("getBoolean("))
    }

    @Test
    fun cardAndOneTimeCodesAreKeptOutOfDisk() {
        val add = SourceScan.functionBody("ClipboardHistory.kt", "addText")
            ?: error("нет addText")
        assertTrue("текст должен распознаваться", add.contains("looksLikeSecretCode(clipped)"))
        assertTrue("эфемерный текст стирается", add.contains("scheduleEphemeralWipe(clipped)"))
        assertFalse(
            "эфемерный текст не должен сохраняться сразу",
            Regex("""if\s*\(ephemeral\)\s*\{\s*save\(\)""").containsMatchIn(add)
        )

        val save = SourceScan.functionBody("ClipboardHistory.kt", "save")
            ?: error("нет save")
        assertTrue(
            "на диск пишутся только неэфемерные записи",
            Regex("""if\s*\(!item\.ephemeral\)""").containsMatchIn(save)
        )
    }

    @Test
    fun cardAndOtpLikeTextsAreRecognised() {
        for (text in listOf(
            "4242 4242 4242 4242",
            "4242-4242-4242-4242",
            "1234567890123",
            "1234567890123456789",
            " 1234 ",
            "123456",
            "12345678"
        )) {
            assertTrue("должно считаться картой или кодом: $text", ClipboardHistory.looksLikeSecretCode(text))
        }
        for (text in listOf(
            "",
            "123",
            "123456789",
            "12345678901234567890",
            "1234abc",
            "hello",
            "1234 5678 9012 3456 7890"
        )) {
            assertFalse("не должно считаться картой или кодом: $text", ClipboardHistory.looksLikeSecretCode(text))
        }
    }

    @Test
    fun passwordManagerPackagesAreRecognisedExactly() {
        for (packageName in listOf(
            "com.x8bit.bitwarden",
            "com.bitwarden.authenticator",
            "com.1password.android",
            "com.lastpass.lpandroid",
            "com.protonpass.android",
            "com.google.android.apps.passwordmanager"
        )) {
            assertTrue("пароль-менеджер должен быть в списке: $packageName", ClipboardHistory.isPasswordManagerPackage(packageName))
        }
        for (packageName in listOf(
            "com.example.chat",
            "com.x8bit.bitwarden.fake",
            "org.keepass",
            ""
        )) {
            assertFalse("посторонний пакет не должен считаться менеджером: $packageName", ClipboardHistory.isPasswordManagerPackage(packageName))
        }
    }

    @Test
    fun clipboardPanelHidesItselfInPasswordFields() {
        for (function in listOf("shouldShowCapsule", "shouldShowScreenshot", "sendScreenshot", "onClipCaptured")) {
            val body = SourceScan.functionBody("ClipboardPanel.kt", function)
                ?: error("нет $function в ClipboardPanel")
            assertTrue("$function должен проверять парольное поле", body.contains("service.isSensitiveInput()"))
        }
    }

    private fun assertGatesBeforeRead(function: String) {
        val body = SourceScan.functionBody("ClipboardHistory.kt", function)
            ?: error("нет $function")
        val password = body.indexOf("isPasswordField()")
        val manager = body.indexOf("isPasswordManagerSource()")
        val read = body.indexOf("readClip()")
        val sensitive = body.indexOf("read.sensitive")
        assertTrue("$function: нет гейта пароля", password >= 0)
        assertTrue("$function: нет гейта пароль-менеджера", manager > password)
        assertTrue("$function: клип читается до проверок", read > manager)
        assertTrue("$function: пометка sensitive проверяется после чтения", sensitive > read)
    }
}
