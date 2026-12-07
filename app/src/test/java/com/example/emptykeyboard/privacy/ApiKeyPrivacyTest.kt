package com.example.emptykeyboard.privacy

import com.example.emptykeyboard.AesGcmTestCipher
import com.example.emptykeyboard.FakePreferences
import com.example.emptykeyboard.ReplySettings
import com.example.emptykeyboard.SecretStore
import com.example.emptykeyboard.SourceScan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P4: API-ключ не хранится и не логируется открытым текстом.
 *
 * Формат проверяется на том же AES/GCM и с тем же `v1:<iv>:<ct>`, что в
 * приложении. Статическая часть закрепляет единое место хранения ключа и
 * маскировку поля ввода.
 */
class ApiKeyPrivacyTest {

    private val legacy = FakePreferences()
    private val secretPrefs = FakePreferences()
    private val store = SecretStore(secretPrefs, AesGcmTestCipher())
    private val key = "sk-test-openai-1234567890"

    @Test
    fun savedKeyIsCiphertextWithVersionedFormat() {
        assertTrue(store.write(key))
        val raw = secretPrefs.getString(SecretStore.KEY, null)
        assertTrue("значение должно быть записано", raw != null)
        assertFalse("открытого ключа в prefs быть не должно", raw!!.contains(key))
        assertFalse("в prefs не должно быть даже префикса ключа", raw.contains("sk-"))
        assertTrue("формат v1:<hex iv>:<hex ct>", Regex("""v1:[0-9a-f]+:[0-9a-f]+""").matches(raw))
    }

    @Test
    fun migratingLegacyKeyLeavesNoPlaintextCopy() {
        legacy.edit().putString(LEGACY_FIELD, key).commit()

        assertEquals(key, ReplySettings.apiKey(store, legacy))

        assertNull("открытая копия удаляется после шифрования", legacy.getString(LEGACY_FIELD, null))
        assertEquals(key, store.read())
        val raw = secretPrefs.getString(SecretStore.KEY, null)
        assertTrue("ключ должен лежать шифротекстом", raw != null && !raw.contains(key))
    }

    @Test
    fun failedEncryptionNeverWritesPlaintext() {
        val failingPrefs = FakePreferences()
        val failing = SecretStore(failingPrefs, com.example.emptykeyboard.FailingSecretCipher())

        assertFalse(failing.write(key))
        assertFalse("при сбое в prefs ничего не пишется", failingPrefs.contains(SecretStore.KEY))
        assertNull(failing.read())
    }

    @Test
    fun keyMaterialLivesOnlyInSecretStoreAndMigration() {
        val filesWithField = SourceScan.files()
            .filter { it.readText().contains("\"$LEGACY_FIELD\"") }
            .map { it.name }
            .toSet()
        assertEquals(
            "имя ключа должно встречаться только в шифрованном хранилище и миграции",
            setOf("SecretStore.kt", "ReplySettings.kt"),
            filesWithField
        )

        for (file in SourceScan.files()) {
            assertFalse(
                "${file.name}: ключ нельзя писать в общие настройки",
                Regex("""putString\s*\(\s*PREF_API_KEY_LEGACY""").containsMatchIn(file.readText())
            )
        }

        val write = SourceScan.functionBody("SecretStore.kt", "write") ?: error("нет write")
        val encrypt = write.indexOf("cipher.encrypt(")
        val save = write.indexOf("putString(KEY")
        assertTrue("ключ должен шифроваться", encrypt >= 0)
        assertTrue("в prefs пишется только шифротекст", save > encrypt)
    }

    @Test
    fun keyFieldIsMaskedAndExcludedFromAutofillAndSaving() {
        // Ключ ответа: поле создаётся в createReplyInput(secret = true).
        val reply = SourceScan.source("MainActivity.kt")
        assertTrue(
            "поле ключа должно быть парольным",
            reply.contains("InputType.TYPE_TEXT_VARIATION_PASSWORD")
        )
        assertTrue(
            "поле ключа не должно попадать в Autofill",
            reply.contains("View.IMPORTANT_FOR_AUTOFILL_NO")
        )
        val replyInput = SourceScan.functionBody("MainActivity.kt", "createReplyInput")
            ?: error("нет createReplyInput в MainActivity.kt")
        assertTrue(
            "состояние поля ключа ответа не должно сохраняться",
            replyInput.contains("setSaveEnabled(false)")
        )

        // Ключ генератора обоев: поле keyInput настраивается в onCreate.
        val generatorOnCreate =
            SourceScan.functionBody("WallpaperGeneratorActivity.kt", "onCreate")
                ?: error("нет onCreate в WallpaperGeneratorActivity.kt")
        assertTrue(
            "состояние поля ключа генератора не должно сохраняться",
            Regex("""\bkeyInput\s*\.\s*setSaveEnabled\s*\(\s*false\s*\)""")
                .containsMatchIn(generatorOnCreate)
        )
    }

    private companion object {
        const val LEGACY_FIELD = "reply_api_key"
    }
}
