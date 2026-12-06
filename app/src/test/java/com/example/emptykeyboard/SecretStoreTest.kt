package com.example.emptykeyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Шифрованное хранилище ключа (P2).
 *
 * Проверяется на JVM тем же AES/GCM и тем же форматом `v1:<iv>:<ct>`, что
 * используются в Android Keystore. Устройство не требуется: шифр подменяется
 * тестовым, а хранилище — in-memory настройками.
 */
class SecretStoreTest {

    private val prefs = FakePreferences()
    private val cipher = AesGcmTestCipher()
    private val store = SecretStore(prefs, cipher)
    private val key = "sk-test-openai-1234567890"

    @Test
    fun writesAndReadsSecret() {
        assertTrue(store.write(key))
        assertEquals(key, store.read())
        assertTrue(store.readValue() is SecretValue.Present)
    }

    @Test
    fun storedValueIsCiphertextNotPlaintext() {
        assertTrue(store.write(key))
        val raw = prefs.getString(SecretStore.KEY, null)
        assertTrue("значение должно быть записано", raw != null)
        val parts = raw!!.split(':')
        assertEquals("формат v1:<iv>:<ct>", 3, parts.size)
        assertEquals("v1", parts[0])
        assertFalse("открытого ключа в настройках быть не должно", raw.contains(key))
        val hex = Regex("[0-9a-f]+")
        assertTrue("IV должен быть в hex", hex.matches(parts[1]))
        assertTrue("шифротекст должен быть в hex", hex.matches(parts[2]))
    }

    @Test
    fun foreignKeyCannotDecrypt() {
        assertTrue(store.write(key))
        // Другой экземпляр шифра = другой ключ, как на новом устройстве.
        val other = SecretStore(prefs, AesGcmTestCipher())
        assertNull(other.read())
        assertTrue(other.isUnreadable())
    }

    @Test
    fun corruptedValueIsUnreadableAndDoesNotThrow() {
        for (raw in listOf("garbage", "v2:00:00", "v1:zz:zz", "v1:00:00")) {
            prefs.edit().putString(SecretStore.KEY, raw).commit()
            assertNull("битое значение не должно читаться: $raw", store.read())
            assertTrue("битое значение должно помечаться: $raw", store.isUnreadable())
        }
    }

    @Test
    fun missingValueIsAbsent() {
        assertNull(store.read())
        assertTrue(store.readValue() === SecretValue.Absent)
        assertFalse(store.isUnreadable())
    }

    @Test
    fun clearRemovesStoredSecret() {
        assertTrue(store.write(key))
        store.clear()
        assertNull(store.read())
        assertFalse(prefs.contains(SecretStore.KEY))
    }

    @Test
    fun emptyValueClearsStoredSecret() {
        assertTrue(store.write(key))
        assertTrue(store.write("   "))
        assertNull(store.read())
    }

    @Test
    fun failedEncryptionDoesNotOverwriteExistingSecret() {
        assertTrue(store.write(key))
        val failing = SecretStore(prefs, FailingSecretCipher())
        assertFalse(failing.write("sk-new"))
        // Прежний шифротекст остаётся читаемым рабочим шифром.
        assertEquals(key, store.read())
    }
}
