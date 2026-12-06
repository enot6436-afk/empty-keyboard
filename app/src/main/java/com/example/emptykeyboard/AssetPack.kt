package com.example.emptykeyboard

import android.content.Context
import org.brotli.dec.BrotliInputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Сжатые ассеты: словари, n-граммы и модель нейросети.
 *
 * В приложении эти файлы лежат сжатыми (brotli), а не в исходном виде:
 * словарь русского языка — 14 МБ в исходном виде и 3,5 МБ в сжатом, и
 * держать в пакете несжатый файл незачем. Сжатый файл устроен так:
 *
 *  * заголовок на 20 байт: подпись, версия, размер исходного файла и его
 *    контрольная сумма;
 *  * дальше поток brotli.
 *
 * Заголовок не сжат, поэтому по нему сразу видно, какой файл распаковывать
 * и куда. Имя распакованного файла собирается из размера и контрольной
 * суммы исходника («dict_ru.bin.v1.14658903-2543864285»): после обновления
 * словаря старое имя не совпадает, старый файл удаляется, а содержимое
 * проверять заново не нужно.
 *
 * Распаковка идёт один раз за установку и всегда в фоне: пока словарь
 * распаковывается, ввод букв не ждёт.
 */
internal object AssetPack {

    private const val TAG = "KB"

    /** Подпись сжатого файла: "EKBR" в little-endian. */
    private const val MAGIC = 0x52424B45

    /** Версия формата сжатого файла. */
    private const val VERSION = 1

    /** Размер заголовка сжатого файла. */
    private const val HEADER_SIZE = 20

    /** Размер буфера при чтении. */
    private const val BUFFER = 256 * 1024

    /** Заголовок сжатого файла. */
    internal class Header(val rawSize: Long, val crc: Int)

    /** Имя сжатого ассета: dict_ru.bin -> dict_ru.bin.br */
    fun packedName(assetName: String): String = "$assetName.br"

    /**
     * Разбирает заголовок сжатого файла.
     *
     * Возвращает null, если подпись или версия не те: такой файл приложение
     * не понимает и в словарь не превращает.
     */
    internal fun parseHeader(head: ByteArray): Header? {
        if (head.size < HEADER_SIZE) return null
        val buffer = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
        if (buffer.int != MAGIC) {
            Diag.e(TAG, "сжатый ассет: неверная подпись")
            return null
        }
        val version = buffer.int
        if (version != VERSION) {
            Diag.e(TAG, "сжатый ассет: неподдерживаемая версия", "version" to version)
            return null
        }
        val rawSize = buffer.long
        val crc = buffer.int
        if (rawSize <= 0L) return null
        return Header(rawSize, crc)
    }

    /**
     * Готовит файл на диске: распаковывает ассет, если распакованной копии
     * ещё нет или она не та (обновили словарь).
     *
     * Возвращает готовый файл или null, если ассета нет либо он не читается.
     * Файл нужен на диске, а не в памяти: словарь и модель отображаются
     * в память через mmap.
     */
    fun prepare(context: Context, assetName: String): File? {
        return try {
            context.assets.open(packedName(assetName)).use { input ->
                val header = readHeader(input) ?: return null
                val target = File(
                    context.filesDir,
                    extractedName(assetName, header.rawSize, header.crc)
                )
                if (target.exists() && target.length() == header.rawSize) {
                    cleanOld(context, assetName, target)
                    return target
                }
                extract(input, target)
                cleanOld(context, assetName, target)
                target
            }
        } catch (t: Throwable) {
            // Файла может не быть: у языка нет своей модели — это не ошибка.
            if (t is java.io.FileNotFoundException) {
                Diag.i(TAG, "сжатого ассета нет", "asset" to assetName)
            } else {
                Diag.e(TAG, "не удалось распаковать ассет", t, "asset" to assetName)
            }
            null
        }
    }

    /**
     * Читает заголовок сжатого файла.
     *
     * Возвращает null, если подпись или версия не те: такой файл приложение
     * не понимает и в словарь не превращает.
     */
    private fun readHeader(input: InputStream): Header? {
        val head = ByteArray(HEADER_SIZE)
        var read = 0
        while (read < head.size) {
            val count = input.read(head, read, head.size - read)
            if (count <= 0) return null
            read += count
        }
        return parseHeader(head)
    }

    /**
     * Распаковывает ассет во временный файл и переименовывает его.
     *
     * Пока файл не переименован, он не считается готовым: прерванная
     * распаковка не оставит половину словаря на диске.
     */
    private fun extract(input: InputStream, target: File) {
        val temporary = File(target.parentFile, target.name + ".tmp")
        temporary.delete()
        try {
            BrotliInputStream(input, BUFFER).use { decompressed ->
                temporary.outputStream().use { output ->
                    val buffer = ByteArray(BUFFER)
                    while (true) {
                        val read = decompressed.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                    }
                }
            }
            if (!temporary.renameTo(target)) {
                temporary.copyTo(target, overwrite = true)
                temporary.delete()
            }
        } catch (t: Throwable) {
            temporary.delete()
            throw t
        }
    }

    /**
     * Убирает файлы прошлых версий: словарь обновился — старый файл больше
     * не нужен, а места он занимает много.
     */
    private fun cleanOld(context: Context, assetName: String, keep: File) {
        val children = context.filesDir.listFiles() ?: return
        for (child in children) {
            if (child == keep) continue
            if (child.name.startsWith("$assetName.")) {
                child.delete()
            }
        }
    }

    /**
     * Имя распакованного файла: версия, размер и контрольная сумма
     * исходника. Обновился словарь — имя изменилось, старый файл не
     * подхватится.
     */
    private fun extractedName(assetName: String, rawSize: Long, crc: Int): String =
        "$assetName.v$VERSION.$rawSize-${crc.toLong() and 0xFFFFFFFFL}"
}
