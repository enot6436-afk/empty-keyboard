package com.example.emptykeyboard

import android.content.Context
import android.os.SystemClock
import org.tensorflow.lite.Interpreter
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import java.util.Arrays

/**
 * Нейросеть-переранжировщик подсказок: маленькая GRU поверх кандидатов
 * n-граммной модели (обучается tools/train_neural.py, тот же корпус
 * OpenSubtitles, что и n-граммы — источник и лицензия в assets/ATTRIBUTION.md).
 *
 * Модель не генерирует слова сама: движок подсказок даёт ей до 20 кандидатов
 * продолжения из n-грамм, а она выставляет каждому оценку. Итоговый рейтинг —
 * смесь оценки n-граммы и оценки нейросети (см. NEURAL_WEIGHT в
 * SuggestionEngine). Файлы модели в assets не обязательны: без них или пока
 * они грузятся, подсказки считаются только по n-граммам.
 *
 * Два файла: neural_<lang>.tflite — int8-модель TensorFlow Lite (LiteRT),
 * neural_<lang>.map — какие индексы словаря dict_<lang>.bin попали в строки
 * эмбеддинга. В приложении оба лежат сжатыми (в assets с расширением .br),
 * распаковываются
 * во внутренний каталог и отображаются в память, в куче целиком не лежат.
 *
 * Вход модели — один int32-массив из 32 строк эмбеддинга: первые 12 — слова
 * текущего предложения (короткое предложение дополняется слева служебной
 * строкой PAD), последние 20 — кандидаты (недостающие — PAD). Слова вне
 * топа словаря и неизвестные слова получают строку UNK. Выход — 20 логитов,
 * softmax считается здесь, лишние кандидаты перед softmax маскируются, как
 * при обучении.
 *
 * Время инференса измеряется: запрос обязан укладываться в 15 мс. Если он
 * не уложился, результат отбрасывается и подсказки остаются чисто
 * n-граммными; после пяти подряд таких промахов нейросеть отключается до
 * конца сессии.
 */
internal class NeuralReranker(private val modelAsset: String, private val mapAsset: String) {

    companion object {
        private const val TAG = "KB"

        /** Подпись карты словаря: "EKNM" в little-endian. */
        private const val MAGIC = 0x4D4E4B45

        private const val FORMAT_VERSION = 1

        /** Заголовок карты словаря. */
        private const val MAP_HEADER = 16

        /** Сколько слов контекста ожидает модель. */
        const val CONTEXT = 12

        /** Сколько кандидатов ожидает модель. */
        const val CANDIDATES = 20

        /** Бюджет одного инференса: он входит в общий бюджет конвейера. */
        const val BUDGET_MS = 8L

        /** Столько промахов бюджета подряд отключают нейросеть до конца сессии. */
        const val OVERRUN_LIMIT = 5
    }

    private val lock = Any()
    private var interpreter: Interpreter? = null
    private var handle: RandomAccessFile? = null

    /** Индексы слов словаря по строкам эмбеддинга. */
    private var dictIndexByRow = IntArray(0)

    /** Те же индексы по возрастанию — для бинарного поиска. */
    private var sortedIndexes = IntArray(0)
    private var sortedRows = IntArray(0)

    /** Строки UNK и PAD: за пределами топа словаря. */
    private var unkRow = 0
    private var padRow = 0

    /** Промахи бюджета подряд. */
    private var overruns = 0
    private var disabled = false

    val isReady: Boolean
        get() = synchronized(lock) { interpreter != null && !disabled }

    /**
     * Готовит нейросеть к работе: распаковывает сжатые модель и карту во
     * внутренний каталог, создаёт интерпретатор. Карта сверяется со словарём:
     * строки эмбеддинга имеют смысл только для того же словаря.
     *
     * Файла может не быть — это не ошибка, клавиатура работает и без него.
     * Распаковка идёт в фоне: ввод букв её не ждёт.
     */
    fun open(context: Context, dictionary: WordDictionary): Boolean {
        synchronized(lock) {
            if (interpreter != null) return true
            if (disabled) return false
            if (!dictionary.isReady) return false
            return try {
                val mapTarget = AssetPack.prepare(context, mapAsset) ?: return false
                readMap(mapTarget, dictionary)

                val modelTarget = AssetPack.prepare(context, modelAsset) ?: return false
                val file = RandomAccessFile(modelTarget, "r")
                val channel = file.channel
                val buffer = channel.map(FileChannel.MapMode.READ_ONLY, 0L, channel.size())
                val options = Interpreter.Options()
                // Один поток: инференс крошечный, лишние потоки только
                // мешают вводу.
                options.numThreads = 1
                interpreter = Interpreter(buffer, options)
                handle = file
                Diag.i(TAG, "нейросеть готова", "asset" to modelAsset, "rows" to dictIndexByRow.size)
                true
            } catch (t: Throwable) {
                // Файл модели — необязательная часть: отсутствие пишем
                // как заметку, а поломанный файл — как ошибку.
                if (t is java.io.FileNotFoundException) {
                    Diag.i(TAG, "нейросети нет — подсказки только по n-граммам", "asset" to modelAsset)
                } else {
                    Diag.e(TAG, "не удалось открыть нейросеть", t, "asset" to modelAsset)
                }
                close()
                false
            }
        }
    }

    fun close() {
        synchronized(lock) {
            try {
                interpreter?.close()
            } catch (_: Throwable) {
            }
            try {
                handle?.close()
            } catch (_: Throwable) {
            }
            interpreter = null
            handle = null
            dictIndexByRow = IntArray(0)
            sortedIndexes = IntArray(0)
            sortedRows = IntArray(0)
        }
    }

    /**
     * Оценки нейросети для кандидатов: по одному числу на кандидата.
     *
     * Контекст — слова текущего предложения (последние 12), кандидаты —
     * индексы слов словаря в порядке n-граммы. Возвращает null, если модель
     * не готова, отключилась или не уложилась в бюджет: тогда вызывающий
     * код оставляет оценки n-грамм без изменений.
     */
    fun score(
        context: List<String>,
        candidates: List<Int>,
        dictionary: WordDictionary
    ): FloatArray? {
        if (candidates.isEmpty()) return null
        val runtime = interpreter ?: return null
        val ids = IntArray(CONTEXT + CANDIDATES) { padRow }

        // Контекст прижимается к правому краю, как при обучении:
        // короткое предложение дополняется PAD слева.
        val words = context.takeLast(CONTEXT)
        var position = CONTEXT - words.size
        for (word in words) {
            val index = dictionary.exactIndex(word)
            ids[position++] = if (index >= 0) rowOf(index) else unkRow
        }

        val count = minOf(candidates.size, CANDIDATES)
        for (index in 0 until count) {
            ids[CONTEXT + index] = rowOf(candidates[index])
        }

        val output = Array(1) { FloatArray(CANDIDATES) }
        val startedAt = SystemClock.uptimeMillis()
        try {
            synchronized(lock) {
                if (disabled) return null
                runtime.run(arrayOf(ids), output)
            }
        } catch (t: Throwable) {
            Diag.e(TAG, "инференс нейросети не удался", t)
            return null
        }
        val elapsed = SystemClock.uptimeMillis() - startedAt
        if (elapsed > BUDGET_MS) {
            overruns++
            if (overruns >= OVERRUN_LIMIT) {
                disabled = true
                Diag.w(TAG, "нейросеть не укладывается в бюджет — отключена", "budget_ms" to BUDGET_MS)
            }
            return null
        }
        overruns = 0

        // Softmax по кандидатам: пустые места маскируются, как при обучении.
        val logits = output[0]
        for (index in count until CANDIDATES) {
            logits[index] = -1e4f
        }
        var maximum = Float.NEGATIVE_INFINITY
        for (index in 0 until count) {
            if (logits[index] > maximum) maximum = logits[index]
        }
        val result = FloatArray(count)
        var total = 0.0f
        for (index in 0 until count) {
            val value = Math.exp((logits[index] - maximum).toDouble()).toFloat()
            result[index] = value
            total += value
        }
        if (total <= 0.0f) return null
        for (index in result.indices) {
            result[index] /= total
        }
        return result
    }

    /** Строка эмбеддинга индекса слова словаря: UNK для слова вне топа. */
    private fun rowOf(dictIndex: Int): Int {
        val position = Arrays.binarySearch(sortedIndexes, dictIndex)
        return if (position >= 0) sortedRows[position] else unkRow
    }

    /**
     * Читает карту словаря и готовит бинарный поиск индексов.
     */
    private fun readMap(target: File, dictionary: WordDictionary) {
        val file = RandomAccessFile(target, "r")
        try {
            val channel = file.channel
            val buffer = channel.map(FileChannel.MapMode.READ_ONLY, 0L, channel.size())
            buffer.order(ByteOrder.LITTLE_ENDIAN)
            if (buffer.int != MAGIC) {
                throw IllegalStateException("карта нейросети: неверная подпись")
            }
            val version = buffer.int
            if (version != FORMAT_VERSION) {
                throw IllegalStateException("карта нейросети: версия $version не поддерживается")
            }
            val dictionaryWords = buffer.int
            if (dictionaryWords != dictionary.wordCount) {
                throw IllegalStateException(
                    "карта нейросети не совпадает со словарём: $dictionaryWords слов " +
                        "против ${dictionary.wordCount}"
                )
            }
            val rows = buffer.int
            if (rows <= 0 ||
                MAP_HEADER + rows.toLong() * 4L > buffer.limit()
            ) {
                throw IllegalStateException("карта нейросети: пустая или битая")
            }
            dictIndexByRow = IntArray(rows)
            for (row in 0 until rows) {
                dictIndexByRow[row] = buffer.int
            }
            unkRow = rows
            padRow = rows + 1

            // Отсортированная копия для бинарного поиска dict-индекс → строка.
            val order = dictIndexByRow.indices.sortedBy { dictIndexByRow[it] }
            sortedIndexes = IntArray(rows)
            sortedRows = IntArray(rows)
            for (position in order.indices) {
                sortedIndexes[position] = dictIndexByRow[order[position]]
                sortedRows[position] = order[position]
            }
        } finally {
            try {
                file.close()
            } catch (_: Throwable) {
            }
        }
    }

    /**
     * Имя распакованного файла задаёт AssetPack: версия, размер и
     * контрольная сумма исходника.
     */
}
