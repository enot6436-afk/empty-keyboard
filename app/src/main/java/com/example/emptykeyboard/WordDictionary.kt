package com.example.emptykeyboard

import android.content.Context
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

/**
 * Слово словаря: индекс записи в бинарном файле и его частота.
 */
internal data class DictionaryWord(val index: Int, val frequency: Int)

/**
 * Слово словаря вместе с текстом: нужно для построения бора слов.
 */
internal data class DictionaryText(val index: Int, val word: String, val frequency: Int)

/**
 * Бинарный словарь подсказок.
 *
 * Файл словаря (dict_ru.bin, dict_en.bin) — это отсортированный массив
 * слов с частотами. В приложении он лежит сжатым (assets/dict_ru.bin.br)
 * и один раз распаковывается во внутренний каталог, а дальше отображается
 * в память (mmap), поэтому в куче лежат только те страницы, к которым
 * реально обращались.
 *
 * Устройство файла:
 *  * заголовок на 64 байта;
 *  * таблица смещений блоков — блоки по 64 слова, внутри блока слова хранятся
 *    с общим префиксом, поэтому слова в блоке занимают мало места;
 *  * сводка блоков — четыре самых частотных слова каждого блока, по ней
 *    подсказки по префиксу собираются без чтения самих слов;
 *  * список индексов нецензурных слов;
 *  * список самых частотных слов словаря.
 *
 * Поиск по префиксу: бинарный поиск по блокам даёт диапазон слов,
 * дальше по сводке блоков выбираются лучшие по частоте.
 * Всё это работает в фоне, ввод букв не ждёт.
 */
internal class WordDictionary {

    companion object {
        private const val TAG = "KB"
        private const val MAGIC = 0x44574B45 // "EKWD"
        private const val FORMAT_VERSION = 1
        private const val SUMMARY_PER_BLOCK = 4
        private const val EMPTY_INDEX = -1

        /** Файлы словарей в assets: имена берутся из единой таблицы языков. */
        const val ASSET_RU = LanguageAssets.DICT_RU
        const val ASSET_EN = LanguageAssets.DICT_EN

        /**
         * Байты за границей диапазона слов: кодировка U+FFFF в UTF-8.
         *
         * Любая буква словаря меньше этих байт, поэтому «префикс + граница»
         * больше любого слова с таким префиксом.
         */
        private val LIMIT_BYTES = byteArrayOf(0xEF.toByte(), 0xBF.toByte(), 0xBF.toByte())
    }

    /** Защищает буферы блока: словарь читают и поток подсказок, и поток ввода. */
    private val lock = Any()

    private var mapped: MappedByteBuffer? = null
    private var handle: RandomAccessFile? = null

    private var entryCount = 0
    private var blockSize = 0
    private var blockCount = 0
    private var blockIndexOffset = 0
    private var summaryOffset = 0
    private var profanityOffset = 0
    private var profanityCount = 0
    private var topOffset = 0
    private var topCount = 0

    private var blockWords = emptyArray<ByteArray>()
    private var blockFrequencies = IntArray(0)
    private var decodedBlock = -1

    /** Буфер разбора блока: слово собирается в него целиком. */
    private val scanBuffer = ByteArray(512)

    val isReady: Boolean
        get() = mapped != null

    /** Сколько слов в словаре: по числу сверяются n-граммы. */
    val wordCount: Int
        get() = entryCount

    /**
     * Готовит словарь к работе: распаковывает сжатый asset во внутренний
     * каталог (один раз за установку) и отображает файл в память.
     *
     * Распаковка идёт в фоне: ввод букв её не ждёт.
     */
    fun open(context: Context, assetName: String): Boolean {
        if (mapped != null) return true
        return try {
            val target = AssetPack.prepare(context, assetName) ?: return false
            openFile(target)
        } catch (t: Throwable) {
            Diag.e(TAG, "не удалось открыть словарь", t, "asset" to assetName)
            close()
            false
        }
    }

    /**
     * Открывает готовый файл словаря: отображает его в память.
     *
     * Так словарь открывается в юнит-тестах на JVM, где assets приложения
     * недоступны, а файл лежит рядом с исходниками.
     */
    fun openFile(file: File): Boolean {
        if (mapped != null) return true
        return try {
            val handle = RandomAccessFile(file, "r")
            val channel = handle.channel
            val buffer = channel.map(FileChannel.MapMode.READ_ONLY, 0L, channel.size())
            buffer.order(ByteOrder.LITTLE_ENDIAN)
            readHeader(buffer)
            mapped = buffer
            this.handle = handle
            Diag.i(
                TAG,
                "словарь готов",
                "file" to file.name,
                "words" to entryCount,
                "blocks" to blockCount,
                "profanity" to profanityCount
            )
            true
        } catch (t: Throwable) {
            Diag.e(TAG, "не удалось открыть словарь", t, "file" to file.name)
            close()
            false
        }
    }

    fun close() {
        try {
            handle?.close()
        } catch (_: Throwable) {
        }
        handle = null
        mapped = null
        decodedBlock = -1
    }

    /**
     * Слово по индексу в файле.
     */
    fun wordAt(index: Int): String? {
        if (index < 0 || index >= entryCount) return null
        return synchronized(lock) {
            val block = index / blockSize
            if (block != decodedBlock) decodeBlock(block)
            val position = index - block * blockSize
            String(blockWords[position], Charsets.UTF_8)
        }
    }

    /**
     * Частота слова по индексу в файле.
     */
    fun frequencyAt(index: Int): Int {
        if (index < 0 || index >= entryCount) return 0
        return synchronized(lock) {
            val block = index / blockSize
            if (block != decodedBlock) decodeBlock(block)
            blockFrequencies[index - block * blockSize]
        }
    }

    /**
     * Диапазон слов с заданным префиксом: первое подходящее слово и первое
     * слово после диапазона.
     */
    fun rangeForPrefix(prefix: String): IntArray {
        if (!isReady) return intArrayOf(0, 0)
        return synchronized(lock) {
            val start = prefix.toByteArray(Charsets.UTF_8)
            val from = lowerBound(start)
            val to = lowerBound(start + LIMIT_BYTES)
            intArrayOf(from, if (to < from) from else to)
        }
    }

    /**
     * Лучшие слова диапазона по частоте.
     *
     * `accept` отсеивает слова прямо при отборе: если часть слов не подходит,
     * добираются следующие по частоте, а не остаётся пустой список.
     */
    fun topByFrequency(
        from: Int,
        to: Int,
        limit: Int,
        accept: ((Int) -> Boolean)? = null
    ): List<DictionaryWord> {
        if (!isReady || from >= to || limit <= 0) return emptyList()
        return synchronized(lock) {
            val best = ArrayList<DictionaryWord>(limit + 1)
            fun offer(index: Int, frequency: Int) {
                if (index < from || index >= to) return
                if (accept != null && !accept(index)) return
                var position = best.size
                while (position > 0 && isBetter(frequency, index, best[position - 1])) {
                    position--
                }
                if (position < limit) {
                    best.add(position, DictionaryWord(index, frequency))
                    if (best.size > limit) best.removeAt(best.size - 1)
                }
            }

            val firstBlock = from / blockSize
            val lastBlock = (to - 1) / blockSize
            if (firstBlock == lastBlock) {
                val count = decodeBlock(firstBlock)
                for (position in 0 until count) {
                    offer(firstBlock * blockSize + position, blockFrequencies[position])
                }
            } else {
                // Крайние блоки разбираем целиком: они обрезаны диапазоном,
                // и сводка блока для них не подходит.
                var count = decodeBlock(firstBlock)
                for (position in 0 until count) {
                    offer(firstBlock * blockSize + position, blockFrequencies[position])
                }
                for (block in (firstBlock + 1) until lastBlock) {
                    val base = summaryOffset + block * SUMMARY_PER_BLOCK * 8
                    for (slot in 0 until SUMMARY_PER_BLOCK) {
                        val index = mapped!!.getInt(base + slot * 8)
                        if (index == EMPTY_INDEX) continue
                        offer(index, mapped!!.getInt(base + slot * 8 + 4))
                    }
                }
                count = decodeBlock(lastBlock)
                for (position in 0 until count) {
                    offer(lastBlock * blockSize + position, blockFrequencies[position])
                }
            }
            best
        }
    }

    /**
     * Лучшие слова диапазона по сводке блоков.
     *
     * В сводке каждого блока лежат четыре самых частотных слова блока, а
     * сами блоки разбирать не нужно. Крайние блоки диапазона обрезаны, поэтому
     * часть их слов в ответ не попадает — на исправлениях это не сказывается.
     */
    fun topBySummary(from: Int, to: Int, limit: Int): List<DictionaryWord> {
        if (!isReady || from >= to || limit <= 0) return emptyList()
        return synchronized(lock) {
            val best = ArrayList<DictionaryWord>(limit + 1)
            fun offer(index: Int, frequency: Int) {
                if (index < from || index >= to) return
                var position = best.size
                while (position > 0 && isBetter(frequency, index, best[position - 1])) {
                    position--
                }
                if (position < limit) {
                    best.add(position, DictionaryWord(index, frequency))
                    if (best.size > limit) best.removeAt(best.size - 1)
                }
            }
            val firstBlock = from / blockSize
            val lastBlock = (to - 1) / blockSize
            for (block in firstBlock..lastBlock) {
                val base = summaryOffset + block * SUMMARY_PER_BLOCK * 8
                for (slot in 0 until SUMMARY_PER_BLOCK) {
                    val index = mapped!!.getInt(base + slot * 8)
                    if (index == EMPTY_INDEX) continue
                    offer(index, mapped!!.getInt(base + slot * 8 + 4))
                }
            }
            best
        }
    }

    /**
     * Самые частотные слова словаря целиком.
     */
    fun topFrequent(limit: Int): List<DictionaryWord> {
        if (!isReady || limit <= 0) return emptyList()
        return synchronized(lock) {
            val result = ArrayList<DictionaryWord>(limit)
            for (slot in 0 until minOf(topCount, limit)) {
                val base = topOffset + slot * 8
                result.add(
                    DictionaryWord(
                        mapped!!.getInt(base),
                        mapped!!.getInt(base + 4)
                    )
                )
            }
            result
        }
    }

    /**
     * Индекс точного совпадения слова, -1 если такого слова нет.
     *
     * Слово сравнивается с блоками по байтам UTF-8: словарь отсортирован по
     * кодам, а порядок байт UTF-8 совпадает с порядком символов. Строки в
     * куче при этом не создаются — поиск идёт после каждой буквы.
     */
    fun exactIndex(word: String): Int {
        if (!isReady || word.isEmpty()) return EMPTY_INDEX
        val target = word.toByteArray(Charsets.UTF_8)
        return synchronized(lock) {
            var low = 0
            var high = blockCount - 1
            var found = -1
            while (low <= high) {
                val middle = (low + high) ushr 1
                if (compareBlockFirst(middle, target) <= 0) {
                    found = middle
                    low = middle + 1
                } else {
                    high = middle - 1
                }
            }
            if (found < 0) return@synchronized EMPTY_INDEX
            val result = findInBlock(found, target)
            if (result >= 0) return@synchronized result
            EMPTY_INDEX
        }
    }

    /**
     * Нецензурное ли слово по индексу в файле.
     */
    fun isProfane(index: Int): Boolean {
        if (!isReady || profanityCount == 0) return false
        return synchronized(lock) {
            var low = 0
            var high = profanityCount - 1
            while (low <= high) {
                val middle = (low + high) ushr 1
                val value = mapped!!.getInt(profanityOffset + middle * 4)
                if (value == index) return@synchronized true
                if (value < index) low = middle + 1 else high = middle - 1
            }
            false
        }
    }

    /**
     * Нецензурное ли слово: проверяется и по словарю, и по обучению пользователя.
     */
    fun isProfaneWord(word: String): Boolean {
        val index = exactIndex(word)
        return index != EMPTY_INDEX && isProfane(index)
    }

    /**
     * Индексы самых частотных слов словаря.
     *
     * Берутся из сводки блоков, где лежат четыре лучших слова каждого
     * блока. Глобальные лидеры всегда среди них: слово, не попавшее в
     * лучшие четыре своего блока, уступает им по частоте. Поэтому список
     * получается почти точным, а словарь целиком перебирать не нужно.
     */
    fun topIndices(limit: Int): IntArray {
        if (!isReady || limit <= 0 || blockCount <= 0) return IntArray(0)
        val buffer = mapped ?: return IntArray(0)
        return synchronized(lock) {
            val total = blockCount * SUMMARY_PER_BLOCK
            val packed = LongArray(total)
            var used = 0
            for (slot in 0 until total) {
                val base = summaryOffset + slot * 8
                val index = buffer.getInt(base)
                if (index == EMPTY_INDEX) continue
                val frequency = buffer.getInt(base + 4)
                // Частота в старших битах, индекс — в младших: сортировка
                // длинными числами идёт по частоте.
                packed[used++] =
                    (frequency.toLong() shl 32) or (index.toLong() and 0xFFFFFFFFL)
            }
            if (used == 0) return@synchronized IntArray(0)
            val sorted = if (used == total) packed else packed.copyOf(used)
            sorted.sort()
            val count = minOf(limit, used)
            val result = IntArray(count)
            for (position in 0 until count) {
                result[position] = (sorted[used - 1 - position] and 0xFFFFFFFFL).toInt()
            }
            result
        }
    }

    /**
     * Слова по индексам: каждый блок разбирается один раз.
     *
     * Индексы могут идти в любом порядке: результат содержит столько же
     * слов, сколько индексов, и лежит в порядке индексов.
     */
    fun textsAt(indices: IntArray): List<DictionaryText> {
        if (!isReady || indices.isEmpty()) return emptyList()
        val result = ArrayList<DictionaryText>(indices.size)
        synchronized(lock) {
            val wanted = indices.copyOf()
            wanted.sort()
            var position = 0
            while (position < wanted.size) {
                val block = wanted[position] / blockSize
                var end = position
                while (end < wanted.size && wanted[end] / blockSize == block) end++
                val limit = end
                scanBlock(block) { index, frequency, bytes, length ->
                    if (position < limit && index == wanted[position]) {
                        result.add(
                            DictionaryText(
                                index,
                                String(bytes, 0, length, Charsets.UTF_8),
                                frequency
                            )
                        )
                        position++
                    }
                    true
                }
                position = limit
            }
        }
        return result
    }

    /**
     * Разбор блока без лишних объектов: слово собирается в общий буфер.
     *
     * Блок устроен так: первое слово целиком, остальные — общим префиксом
     * с суффиксом. Суффикс дописывается в буфер, где уже лежит префикс,
     * поэтому строки для слов не создаются.
     */
    private fun scanBlock(
        block: Int,
        sink: (index: Int, frequency: Int, bytes: ByteArray, length: Int) -> Boolean
    ): Int {
        val buffer = mapped ?: return 0
        var position = buffer.getInt(blockIndexOffset + block * 4)
        val count = buffer.get(position).toInt() and 0xFF
        position++
        var length = 0
        for (index in 0 until count) {
            val shared: Int
            val suffixLength: Int
            if (index == 0) {
                length = buffer.get(position).toInt() and 0xFF
                position++
                for (offset in 0 until length) {
                    scanBuffer[offset] = buffer.get(position + offset)
                }
                position += length
                shared = 0
                suffixLength = length
            } else {
                shared = buffer.get(position).toInt() and 0xFF
                position++
                suffixLength = buffer.get(position).toInt() and 0xFF
                position++
                for (offset in 0 until suffixLength) {
                    scanBuffer[shared + offset] = buffer.get(position + offset)
                }
                position += suffixLength
                length = shared + suffixLength
            }
            var frequency = 0
            var shift = 0
            while (true) {
                val byte = buffer.get(position++).toInt() and 0xFF
                frequency = frequency or ((byte and 0x7F) shl shift)
                if (byte and 0x80 == 0) break
                shift += 7
            }
            if (!sink(block * blockSize + index, frequency, scanBuffer, length)) return count
        }
        return count
    }

    /**
     * Сравнивает первое слово блока с заданными байтами.
     *
     * Возвращает -1, 0 или 1 — как compareTo. Строки не создаются: поиск
     * слова идёт после каждой буквы, и лишние строки на этом пути дороги.
     */
    private fun compareBlockFirst(block: Int, target: ByteArray): Int {
        val buffer = mapped ?: return 1
        val position = buffer.getInt(blockIndexOffset + block * 4)
        val length = buffer.get(position + 1).toInt() and 0xFF
        val base = position + 2
        val common = if (length < target.size) length else target.size
        for (index in 0 until common) {
            val left = buffer.get(base + index).toInt() and 0xFF
            val right = target[index].toInt() and 0xFF
            if (left != right) return if (left < right) -1 else 1
        }
        return when {
            length == target.size -> 0
            length < target.size -> -1
            else -> 1
        }
    }

    /**
     * Ищет слово внутри блока, не разбирая блок целиком.
     *
     * Возвращает индекс слова при точном совпадении. Если слова в блоке нет,
     * возвращается отрицательное значение: минус позиция, на которой оно
     * стояло бы в отсортированном порядке, минус один.
     */
    private fun findInBlock(block: Int, target: ByteArray): Int {
        val buffer = mapped ?: return EMPTY_INDEX
        var position = buffer.getInt(blockIndexOffset + block * 4)
        val count = buffer.get(position).toInt() and 0xFF
        position++
        var length = buffer.get(position).toInt() and 0xFF
        position++
        for (offset in 0 until length) {
            scanBuffer[offset] = buffer.get(position + offset)
        }
        position += length
        position = skipFrequency(buffer, position)
        for (index in 0 until count) {
            if (index > 0) {
                val shared = buffer.get(position).toInt() and 0xFF
                position++
                val suffixLength = buffer.get(position).toInt() and 0xFF
                position++
                for (offset in 0 until suffixLength) {
                    scanBuffer[shared + offset] = buffer.get(position + offset)
                }
                position += suffixLength
                length = shared + suffixLength
                position = skipFrequency(buffer, position)
            }
            val comparison = compareBytes(scanBuffer, length, target)
            if (comparison == 0) return block * blockSize + index
            if (comparison > 0) return -(block * blockSize + index) - 1
        }
        return -(block * blockSize + count) - 1
    }

    /** Сравнивает собранное слово блока с искомыми байтами. */
    private fun compareBytes(word: ByteArray, length: Int, target: ByteArray): Int {
        val common = if (length < target.size) length else target.size
        for (index in 0 until common) {
            val left = word[index].toInt() and 0xFF
            val right = target[index].toInt() and 0xFF
            if (left != right) return if (left < right) -1 else 1
        }
        return when {
            length == target.size -> 0
            length < target.size -> -1
            else -> 1
        }
    }

    /** Пропускает частоту слова в потоке varint. */
    private fun skipFrequency(buffer: MappedByteBuffer, position: Int): Int {
        var current = position
        while (true) {
            val byte = buffer.get(current).toInt() and 0xFF
            current++
            if (byte and 0x80 == 0) return current
        }
    }

    /**
     * Первый индекс слова, не меньшего заданного.
     */
    private fun lowerBound(target: ByteArray): Int {
        val buffer = mapped ?: return 0
        if (entryCount == 0) return 0
        var low = 0
        var high = blockCount - 1
        var found = -1
        while (low <= high) {
            val middle = (low + high) ushr 1
            if (compareBlockFirst(middle, target) <= 0) {
                found = middle
                low = middle + 1
            } else {
                high = middle - 1
            }
        }
        if (found < 0) return 0
        val result = findInBlock(found, target)
        if (result >= 0) return result
        val insert = -result - 1
        return if (insert > entryCount) entryCount else insert
    }

    /**
     * Разбирает блок: слова восстанавливаются из общего префикса.
     */
    private fun decodeBlock(block: Int): Int {
        val buffer = mapped ?: return 0
        var position = buffer.getInt(blockIndexOffset + block * 4)
        val count = buffer.get(position).toInt() and 0xFF
        position++
        val firstLength = buffer.get(position).toInt() and 0xFF
        position++
        var word = ByteArray(firstLength)
        for (index in 0 until firstLength) {
            word[index] = buffer.get(position + index)
        }
        position += firstLength
        var frequency = 0
        var shift = 0
        while (true) {
            val byte = buffer.get(position++).toInt() and 0xFF
            frequency = frequency or ((byte and 0x7F) shl shift)
            if (byte and 0x80 == 0) break
            shift += 7
        }
        blockWords[0] = word
        blockFrequencies[0] = frequency
        for (index in 1 until count) {
            val shared = buffer.get(position++).toInt() and 0xFF
            val suffixLength = buffer.get(position++).toInt() and 0xFF
            val suffix = ByteArray(suffixLength)
            for (offset in 0 until suffixLength) {
                suffix[offset] = buffer.get(position + offset)
            }
            position += suffixLength
            frequency = 0
            shift = 0
            while (true) {
                val byte = buffer.get(position++).toInt() and 0xFF
                frequency = frequency or ((byte and 0x7F) shl shift)
                if (byte and 0x80 == 0) break
                shift += 7
            }
            val merged = ByteArray(shared + suffixLength)
            System.arraycopy(word, 0, merged, 0, shared)
            System.arraycopy(suffix, 0, merged, shared, suffixLength)
            word = merged
            blockWords[index] = word
            blockFrequencies[index] = frequency
        }
        decodedBlock = block
        return count
    }

    private fun isBetter(frequency: Int, index: Int, other: DictionaryWord): Boolean =
        frequency > other.frequency ||
            (frequency == other.frequency && index < other.index)

    private fun readHeader(buffer: MappedByteBuffer) {
        if (buffer.getInt(0) != MAGIC) {
            throw IllegalStateException("словарь: неверная подпись")
        }
        val version = buffer.getInt(4)
        if (version != FORMAT_VERSION) {
            throw IllegalStateException("словарь: неподдерживаемая версия $version")
        }
        entryCount = buffer.getInt(12)
        blockSize = buffer.getInt(16)
        blockCount = buffer.getInt(20)
        blockIndexOffset = buffer.getInt(24)
        summaryOffset = buffer.getInt(28)
        profanityOffset = buffer.getInt(32)
        profanityCount = buffer.getInt(36)
        topOffset = buffer.getInt(44)
        topCount = buffer.getInt(48)
        if (blockSize <= 0 || blockCount <= 0) {
            throw IllegalStateException("словарь: пустой")
        }
        blockWords = Array(blockSize) { ByteArray(0) }
        blockFrequencies = IntArray(blockSize)
    }
}
