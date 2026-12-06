package com.example.emptykeyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Миграция старого открытого API-ключа в шифрованное хранилище (P2).
 *
 * Главное правило: открытая копия удаляется только после того, как
 * шифротекст успешно записан. При сбое шифрования старый ключ остаётся и
 * продолжает работать.
 */
class ReplySettingsMigrationTest {

    private val legacy = FakePreferences()
    private val secretPrefs = FakePreferences()
    private val store = SecretStore(secretPrefs, AesGcmTestCipher())

    private val legacyKeyField = "reply_api_key"
    private val oldKey = "sk-old-plaintext-key"

    @Test
    fun migratesPlaintextKeyAndRemovesIt() {
        legacy.edit().putString(legacyKeyField, oldKey).commit()

        assertEquals(oldKey, ReplySettings.apiKey(store, legacy))

        assertNull("старый открытый ключ должен исчезнуть", legacy.getString(legacyKeyField, null))
        assertEquals(oldKey, store.read())
        val raw = secretPrefs.getString(SecretStore.KEY, null)
        assertTrue(raw != null)
        assertFalse("в новом хранилище не должно быть открытого ключа", raw!!.contains(oldKey))
    }

    @Test
    fun failureKeepsOldPlaintextKey() {
        legacy.edit().putString(legacyKeyField, oldKey).commit()
        val failingPrefs = FakePreferences()
        val failing = SecretStore(failingPrefs, FailingSecretCipher())

        assertEquals("при сбое ключ всё ещё доступен", oldKey, ReplySettings.apiKey(failing, legacy))

        assertEquals(oldKey, legacy.getString(legacyKeyField, null))
        assertFalse("в хранилище не должно появиться полузаписанное значение", failingPrefs.contains(SecretStore.KEY))
    }

    @Test
    fun existingEncryptedKeyWinsAndLegacyCopyIsCleaned() {
        assertTrue(store.write("sk-new-encrypted"))
        legacy.edit().putString(legacyKeyField, oldKey).commit()

        assertEquals("sk-new-encrypted", ReplySettings.apiKey(store, legacy))
        assertNull(legacy.getString(legacyKeyField, null))
    }

    @Test
    fun saveWritesCiphertextAndRemovesLegacyKey() {
        legacy.edit().putString(legacyKeyField, oldKey).commit()

        val saved = ReplySettings.save(
            store,
            legacy,
            " sk-saved ",
            " https://example.test/v1 ",
            " test-model "
        )

        assertTrue(saved)
        assertEquals("sk-saved", store.read())
        assertEquals("https://example.test/v1", legacy.getString("reply_endpoint", null))
        assertEquals("test-model", legacy.getString("reply_model", null))
        assertNull(legacy.getString(legacyKeyField, null))
        assertFalse(
            "в новом хранилище не должно быть открытого ключа",
            secretPrefs.getString(SecretStore.KEY, null)!!.contains("sk-saved")
        )
    }

    @Test
    fun failedSaveKeepsExistingSecretAndLegacyKey() {
        assertTrue(store.write("sk-existing"))
        legacy.edit().putString(legacyKeyField, oldKey).commit()
        val failing = SecretStore(secretPrefs, FailingSecretCipher())

        val saved = ReplySettings.save(failing, legacy, "sk-attempt", "e", "m")

        assertFalse(saved)
        assertEquals("sk-existing", store.read())
        assertEquals("старый ключ не теряется при сбое", oldKey, legacy.getString(legacyKeyField, null))
    }

    @Test
    fun clearRemovesSecretAndAllLegacyFields() {
        assertTrue(store.write("sk-existing"))
        legacy.edit()
            .putString(legacyKeyField, oldKey)
            .putString("reply_endpoint", "https://example.test/v1")
            .putString("reply_model", "m")
            .commit()

        ReplySettings.clear(store, legacy)

        assertNull(store.read())
        assertNull(legacy.getString(legacyKeyField, null))
        assertNull(legacy.getString("reply_endpoint", null))
        assertNull(legacy.getString("reply_model", null))
    }

    @Test
    fun unreadableSecretWithoutLegacyIsReportedAsMissingKey() {
        assertTrue(store.write("sk-encrypted"))
        val other = SecretStore(secretPrefs, AesGcmTestCipher())

        assertEquals("", ReplySettings.apiKey(other, legacy))
        assertTrue(ReplySettings.keyUnreadable(other, legacy))
    }

    @Test
    fun unreadableSecretWithLegacyRecoversByReEncrypting() {
        assertTrue(store.write("sk-encrypted"))
        legacy.edit().putString(legacyKeyField, oldKey).commit()
        val other = SecretStore(secretPrefs, AesGcmTestCipher())

        assertEquals(oldKey, ReplySettings.apiKey(other, legacy))
        assertEquals(oldKey, other.read())
        assertFalse(ReplySettings.keyUnreadable(other, legacy))
    }
}
