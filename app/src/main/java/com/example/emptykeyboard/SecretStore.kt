package com.example.emptykeyboard

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Результат чтения секрета: нет, прочитан или сохранён, но не расшифровывается. */
internal sealed class SecretValue {
    class Present(val value: String) : SecretValue()
    object Absent : SecretValue()
    object Unreadable : SecretValue()
}

/** Параметры шифрования: отдельный IV и шифротекст с тегом GCM. */
internal class CipherPayload(val iv: ByteArray, val ciphertext: ByteArray)

/**
 * Шифр для секретов.
 *
 * В приложении используется Android Keystore, в тестах на JVM — тот же
 * AES/GCM на обычном ключе. Интерфейс отделяет хранилище от шифра, чтобы
 * формат записи и миграцию можно было проверить без устройства.
 */
internal interface SecretCipher {
    fun encrypt(plain: ByteArray): CipherPayload
    fun decrypt(iv: ByteArray, ciphertext: ByteArray): ByteArray
}

/**
 * Зашифрованное хранилище секретов в отдельном файле настроек `ek_secrets`.
 *
 * В файле лежит только строка вида `v1:<iv>:<ct>` — IV и шифротекст в hex.
 * Ключ шифрования не покидает Android Keystore, поэтому скопировать файл
 * настроек на другое устройство недостаточно для чтения секрета.
 */
internal class SecretStore(
    private val prefs: SharedPreferences,
    private val cipher: SecretCipher
) {

    /** Читает секрет: `null`, если его нет или расшифровать не удалось. */
    fun read(): String? = (readValue() as? SecretValue.Present)?.value

    /** Состояние секрета: отсутствует, прочитан или повреждён. */
    fun readValue(): SecretValue {
        val raw = prefs.getString(KEY, null)
        if (raw.isNullOrEmpty()) return SecretValue.Absent
        val payload = parse(raw) ?: return SecretValue.Unreadable
        return try {
            SecretValue.Present(
                String(cipher.decrypt(payload.iv, payload.ciphertext), Charsets.UTF_8)
            )
        } catch (t: Throwable) {
            Diag.e(TAG, "secret decrypt failed", t)
            SecretValue.Unreadable
        }
    }

    /** Сохранён ли секрет, который не удаётся расшифровать. */
    fun isUnreadable(): Boolean = readValue() === SecretValue.Unreadable

    /**
     * Шифрует и записывает секрет. Пустое значение удаляет запись.
     *
     * Запись выполняется через `commit`, чтобы вызывающий код знал, что
     * шифротекст уже на диске, прежде чем удалять старую открытую копию.
     */
    fun write(value: String): Boolean {
        val clean = value.trim()
        if (clean.isEmpty()) {
            clear()
            return true
        }
        return try {
            val payload = cipher.encrypt(clean.toByteArray(Charsets.UTF_8))
            prefs.edit().putString(KEY, encode(payload)).commit()
        } catch (t: Throwable) {
            Diag.e(TAG, "secret encrypt failed", t)
            false
        }
    }

    /** Удаляет секрет. */
    fun clear() {
        prefs.edit().remove(KEY).commit()
    }

    private fun parse(raw: String): CipherPayload? {
        val parts = raw.split(':')
        if (parts.size != 3 || parts[0] != VERSION) return null
        return try {
            CipherPayload(fromHex(parts[1]), fromHex(parts[2]))
        } catch (t: IllegalArgumentException) {
            Diag.w(TAG, "secret payload malformed")
            null
        }
    }

    companion object {

        /** Имя отдельного файла настроек: в бэкап не попадает. */
        const val PREFS_NAME = "ek_secrets"

        /** Ключ секрета внутри файла. */
        const val KEY = "reply_api_key"

        private const val VERSION = "v1"
        private const val TAG = "SecretStore"

        /** Хранилище приложения: отдельный prefs-файл и Android Keystore. */
        fun forContext(context: Context): SecretStore =
            SecretStore(
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
                KeystoreSecretCipher()
            )

        private fun encode(payload: CipherPayload): String =
            VERSION + ":" + toHex(payload.iv) + ":" + toHex(payload.ciphertext)

        private fun toHex(bytes: ByteArray): String {
            val out = CharArray(bytes.size * 2)
            var index = 0
            for (byte in bytes) {
                val value = byte.toInt() and 0xFF
                out[index++] = HEX[value ushr 4]
                out[index++] = HEX[value and 0x0F]
            }
            return String(out)
        }

        private fun fromHex(hex: String): ByteArray {
            require(hex.length % 2 == 0) { "hex length" }
            val out = ByteArray(hex.length / 2)
            for (i in out.indices) {
                val high = hexDigit(hex[i * 2])
                val low = hexDigit(hex[i * 2 + 1])
                out[i] = ((high shl 4) or low).toByte()
            }
            return out
        }

        private fun hexDigit(char: Char): Int = when (char) {
            in '0'..'9' -> char - '0'
            in 'a'..'f' -> char - 'a' + 10
            in 'A'..'F' -> char - 'A' + 10
            else -> throw IllegalArgumentException("hex digit")
        }

        private val HEX = "0123456789abcdef".toCharArray()
    }
}

/**
 * AES/GCM через Android Keystore.
 *
 * Ключ создаётся при первом сохранении и остаётся в Keystore; наружу
 * отдаются только IV и шифротекст. Если ключ потерян (например, после
 * восстановления резервной копии на новом устройстве), расшифровка
 * заканчивается ошибкой — вызывающий код обязан предложить ввод ключа.
 */
internal class KeystoreSecretCipher(
    private val alias: String = DEFAULT_ALIAS
) : SecretCipher {

    override fun encrypt(plain: ByteArray): CipherPayload {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        return CipherPayload(cipher.iv, cipher.doFinal(plain))
    }

    override fun decrypt(iv: ByteArray, ciphertext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            getKey(),
            GCMParameterSpec(GCM_TAG_BITS, iv)
        )
        return cipher.doFinal(ciphertext)
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        val existing = keyStore.getEntry(alias, null)
        if (existing is KeyStore.SecretKeyEntry) return existing.secretKey
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(KEY_SIZE_BITS)
                .build()
        )
        return generator.generateKey()
    }

    private fun getKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        val entry = keyStore.getEntry(alias, null)
        if (entry is KeyStore.SecretKeyEntry) return entry.secretKey
        throw IllegalStateException("secret key missing")
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val DEFAULT_ALIAS = "empty_keyboard_secrets_v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val KEY_SIZE_BITS = 256
        const val GCM_TAG_BITS = 128
    }
}
