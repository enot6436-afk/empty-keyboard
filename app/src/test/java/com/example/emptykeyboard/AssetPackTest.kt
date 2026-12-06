package com.example.emptykeyboard

import org.brotli.dec.BrotliInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.InputStream
import java.util.zip.CRC32

/**
 * Сжатые ассеты: проверка упаковки.
 *
 * Приложение получает словари и модели в сжатом виде, а на диск распаковывает
 * их само. Проверка делает то же самое: читает сжатый файл из assets,
 * распаковывает его тем же декодером, что и приложение, и сверяет с исходным
 * файлом из `lm/`.
 *
 * Так видно сразу, если упаковка расходится с исходником: приложение взяло бы
 * старый или битый словарь.
 */
class AssetPackTest {

    /** Файлы, которые упаковываются в приложение. */
    private val names = listOf(
        "dict_ru.bin",
        "dict_en.bin",
        "ngrams_ru.bin",
        "ngrams_en.bin",
        "neural_ru.tflite",
        "neural_ru.map"
    )

    @Test
    fun сжатые_ассеты_совпадают_с_исходниками() {
        for (name in names) {
            val packed = File(assetsDir(), "$name.br")
            assertTrue("нет сжатого файла $name.br", packed.isFile)
            val raw = File(lmDir(), name)
            assertTrue("нет исходного файла $name", raw.isFile)

            val decoded = decode(packed)
            assertEquals("$name: размер не совпал", raw.length().toInt(), decoded.size)
            assertTrue("$name: содержимое не совпало", raw.readBytes().contentEquals(decoded))
        }
    }

    @Test
    fun заголовок_совпадает_с_исходником() {
        for (name in names) {
            val packed = File(assetsDir(), "$name.br")
            val raw = File(lmDir(), name)
            val head = ByteArray(20)
            packed.inputStream().use { input ->
                var read = 0
                while (read < head.size) {
                    val count = input.read(head, read, head.size - read)
                    if (count <= 0) break
                    read += count
                }
            }
            val header = AssetPack.parseHeader(head)
            assertNotNull("$name: заголовок не разобрался", header)
            assertEquals("$name: размер в заголовке", raw.length(), header!!.rawSize)

            val crc = CRC32()
            raw.inputStream().use { input -> crc.update(readAll(input)) }
            assertEquals(
                "$name: контрольная сумма в заголовке",
                crc.value,
                header.crc.toLong() and 0xFFFFFFFFL
            )
        }
    }

    @Test
    fun битый_заголовок_не_принимается() {
        val head = ByteArray(20)
        assertEquals(null, AssetPack.parseHeader(head))
        assertEquals(null, AssetPack.parseHeader(ByteArray(4)))
    }

    /** Распаковывает сжатый файл тем же декодером, что и приложение. */
    private fun decode(packed: File): ByteArray {
        packed.inputStream().use { input ->
            val head = ByteArray(20)
            var read = 0
            while (read < head.size) {
                val count = input.read(head, read, head.size - read)
                if (count <= 0) break
                read += count
            }
            val out = java.io.ByteArrayOutputStream()
            BrotliInputStream(input, 256 * 1024).use { decompressed ->
                val buffer = ByteArray(256 * 1024)
                while (true) {
                    val count = decompressed.read(buffer)
                    if (count <= 0) break
                    out.write(buffer, 0, count)
                }
            }
            return out.toByteArray()
        }
    }

    private fun readAll(input: InputStream): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(256 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count <= 0) break
            out.write(buffer, 0, count)
        }
        return out.toByteArray()
    }

    /** Каталог со сжатыми ассетами приложения. */
    private fun assetsDir(): File {
        val candidates = listOf(
            File("src/main/assets"),
            File("app/src/main/assets"),
            File("../app/src/main/assets")
        )
        for (candidate in candidates) {
            if (File(candidate, "dict_ru.bin.br").exists()) return candidate
        }
        throw AssertionError("не найден каталог со сжатыми ассетами")
    }

    /** Каталог с исходными файлами: тест запускается из корня модуля. */
    private fun lmDir(): File {
        val candidates = listOf(
            File("lm"),
            File("../lm"),
            File("app/lm")
        )
        for (candidate in candidates) {
            if (File(candidate, "dict_ru.bin").exists()) return candidate
        }
        throw AssertionError("не найден каталог с бинарниками словаря")
    }
}
