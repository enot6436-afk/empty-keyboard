package com.example.emptykeyboard

import android.content.Context
import com.example.emptykeyboard.EmptyKeyboardService.Language
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import kotlin.math.pow

/**
 * Пользовательская n-граммная модель: то, чему клавиатура научилась на фразах.
 *
 * Модель лежит в приватном файле приложения (по файлу на язык) и держит в
 * памяти словарь пользователя и n-граммы до четвёртого порядка. Сети здесь
 * нет вообще: файл только читается и пишется на устройстве.
 *
 * Обучение идёт фразами, а не буквами. Движок отдаёт модели слова предложения
 * на границе — пробел, точка, Enter, — а модель считает по ним униграммы,
 * биграммы, триграммы и квадриграммы.
 *
 * Данные лежат срезами по типу контекста: чат, поиск, почта, заметки и
 * прочее учатся отдельно. В чатах набирается неформальная лексика, в заметках
 * — своя, и одно другому не мешает. Внутри среза хранятся только счётчики
 * n-грамм с меткой типа: истории текста нет ни в памяти, ни на диске.
 *
 * Вес записи падает со временем: свежий ввод весит больше, старый почти
 * забывается (период затухания — [HALF_LIFE_DAYS] дней). Поэтому модель помнит
 * то, что пользователь вводил недавно, и почти не помнит то, что было месяц
 * назад.
 *
 * Размер хранилища ограничен ([MAX_BYTES]): когда он превышен, из модели
 * вытесняются самые старые записи.
 */
internal class UserModel(private val context: Context, private val language: Language) {

    companion object {
        private const val TAG = "KB"

        /** Заголовок файла модели: «EKUM». */
        private const val MAGIC = 0x4D554B45

        /**
         * Версия формата файла модели.
         *
         * В версии 1 модель была одна на язык; в версии 2 у каждой записи
         * есть тип контекста, и данные лежат срезами.
         */
        private const val VERSION = 2

        /** Версия формата, из которой данные переносятся в срезы. */
        private const val LEGACY_VERSION = 1

        /** Максимальный порядок n-граммы: четыре слова. */
        const val MAX_ORDER = 4

        /** Затухание: вес падает вдвое за HALF_LIFE_DAYS дней. */
        const val HALF_LIFE_DAYS = 30.0

        /** Лимит хранилища: 20 МБ, при переполнении вытесняется старое. */
        const val MAX_BYTES = 20L * 1024L * 1024L

        /** Сколько вводов нужно, чтобы новое слово попало в словарь пользователя. */
        const val PENDING_THRESHOLD = 3

        /** Столько вводов — и слово считается своим. */
        const val USER_WORD_THRESHOLD = 2.0

        /** Столько вводов нужно, чтобы доля пользовательской модели доросла вдвое. */
        const val BLEND_HALF_EVENTS = 300.0

        /** Сколько продолжений хранится у одного контекста. */
        const val MAX_CONTINUATIONS = 32

        /** Сколько слов пользователя отдаём подсказкам за раз. */
        const val MAX_WORDS = 2000

        /** Как часто модель пишется на диск, миллисекунд. */
        const val SAVE_INTERVAL_MS = 10_000L

        /** Сколько дней живёт счётчик незнакомого слова. */
        const val PENDING_MAX_AGE_DAYS = 90.0

        /** Вес ниже этого считается пустым: запись можно выбросить. */
        const val MIN_WEIGHT = 0.01

        /** Разделитель слов в ключе n-граммы. */
        private const val SEPARATOR = "\u0001"

        /** Код языка: используется в имени файла. */
        fun code(language: Language): String = if (language == Language.RU) "ru" else "en"

        /** Отпечаток файла: время изменения и размер. */
        fun stampOf(file: File): Pair<Long, Long> =
            if (file.exists()) file.lastModified() to file.length() else 0L to -1L
    }

    /** Запись модели: счётчик и время последнего ввода. */
    private class Stat {
        var count = 0.0
        var lastSeen = 0L
    }

    /**
     * Срез модели под один тип контекста: свой словарь, свои n-граммы и свой
     * счётчик вводов.
     */
    private class Slice {
        val unigrams = HashMap<String, Stat>()
        val ngrams = arrayOfNulls<HashMap<String, HashMap<String, Stat>>>(MAX_ORDER - 1)
            .map { HashMap<String, HashMap<String, Stat>>() }
            .toTypedArray()
        val pending = HashMap<String, Stat>()
        var events = 0.0

        fun clear() {
            unigrams.clear()
            for (table in ngrams) table.clear()
            pending.clear()
            events = 0.0
        }

        fun isEmpty(): Boolean =
            unigrams.isEmpty() && pending.isEmpty() && ngrams.all { it.isEmpty() }
    }

    /** Прочитанный срез: тип контекста и его таблицы. */
    private class SliceData(
        val type: InputContextType,
        val unigrams: HashMap<String, Stat>,
        val ngrams: Array<HashMap<String, HashMap<String, Stat>>>,
        val pending: HashMap<String, Stat>,
        val events: Double
    )

    private val lock = Any()

    /** Срезы модели: тип контекста → его данные. */
    private val slices = LinkedHashMap<InputContextType, Slice>()

    private var loaded = false
    private var dirty = false
    private var lastSave = 0L

    /** Отпечаток файла, из которого читалась модель: (время, размер). */
    private var stamp: Pair<Long, Long> = 0L to -1L

    // --- Обучение ------------------------------------------------------------

    /**
     * Учит модель на фразе.
     *
     * @param words слова фразы целиком.
     * @param fromIndex индекс первого слова, которого модель ещё не видела:
     *   остальные слова фразы уже учтены и повторно не считаются.
     * @param type тип контекста: в него идёт обучение.
     * @param knownWord проверка, что слово есть в базовом словаре.
     */
    fun train(
        words: List<String>,
        fromIndex: Int,
        type: InputContextType,
        knownWord: (String) -> Boolean
    ) {
        if (words.isEmpty()) return
        if (!type.learns) return
        ensureLoaded()
        val now = System.currentTimeMillis()
        var trained = 0
        synchronized(lock) {
            val slice = sliceFor(type)
            for (index in fromIndex.coerceAtLeast(0) until words.size) {
                val word = words[index]
                if (!isVocabulary(slice, word, knownWord)) {
                    // Новое слово: в словарь пользователя попадает не сразу,
                    // а после нескольких вводов.
                    val seen = countPending(slice, word, now)
                    if (seen < PENDING_THRESHOLD) continue
                    slice.pending.remove(word)
                }
                addStat(slice.unigrams, word, now)
                for (order in 2..minOf(MAX_ORDER, index + 1)) {
                    val context = words.subList(index - order + 1, index)
                        .joinToString(SEPARATOR)
                    val entries = slice.ngrams[order - 2].getOrPut(context) { HashMap() }
                    addStat(entries, word, now)
                    trimContinuations(entries, now)
                }
                trained++
            }
            if (trained > 0) {
                slice.events += trained
                dirty = true
                enforceLimit(now)
            }
        }
        if (trained > 0 && dirty && now - lastSave > SAVE_INTERVAL_MS) save()
    }

    /** Срез модели по типу контекста. */
    private fun sliceFor(type: InputContextType): Slice =
        slices.getOrPut(type) { Slice() }

    /** Слово уже известно модели: есть в базовом словаре или выучено раньше. */
    private fun isVocabulary(
        slice: Slice,
        word: String,
        knownWord: (String) -> Boolean
    ): Boolean {
        if (knownWord(word)) return true
        val stat = slice.unigrams[word] ?: return false
        return stat.count > 0.0
    }

    /** Счётчик незнакомого слова: сколько раз его вводили. */
    private fun countPending(slice: Slice, word: String, now: Long): Int {
        val stat = slice.pending.getOrPut(word) { Stat() }
        val ageDays = (now - stat.lastSeen).coerceAtLeast(0L) / 86_400_000.0
        if (ageDays > PENDING_MAX_AGE_DAYS) stat.count = 0.0
        stat.count += 1.0
        stat.lastSeen = now
        return stat.count.toInt()
    }

    /**
     * Добавляет ввод к записи: старый вес затухает, новый прибавляется.
     */
    private fun addStat(table: HashMap<String, Stat>, key: String, now: Long) {
        val stat = table.getOrPut(key) { Stat() }
        stat.count = decayed(stat, now) + 1.0
        stat.lastSeen = now
    }

    /** У контекста остаётся только самое частое продолжение. */
    private fun trimContinuations(entries: HashMap<String, Stat>, now: Long) {
        if (entries.size <= MAX_CONTINUATIONS) return
        val weakest = entries.minByOrNull { decayed(it.value, now) } ?: return
        entries.remove(weakest.key)
    }

    /**
     * Вытеснение старого: когда модель переросла лимит, из неё уходят самые
     * давние записи — свежие вводы остаются.
     */
    private fun enforceLimit(now: Long) {
        if (estimatedBytes() <= MAX_BYTES) return
        val removable = ArrayList<Pair<HashMap<String, Stat>, String>>()
        for (slice in slices.values) {
            for (word in slice.unigrams.keys) removable.add(slice.unigrams to word)
            for (table in slice.ngrams) {
                for (entries in table.values) {
                    for (word in entries.keys) removable.add(entries to word)
                }
            }
        }
        removable.sortBy { (table, key) -> table[key]?.lastSeen ?: 0L }
        var size = estimatedBytes()
        for ((table, key) in removable) {
            if (size <= MAX_BYTES) break
            val stat = table[key] ?: continue
            size -= key.length + 24L
            table.remove(key)
        }
        for (slice in slices.values) {
            for (table in slice.ngrams) {
                val empty = table.filterValues { it.isEmpty() }.keys.toList()
                for (key in empty) table.remove(key)
            }
            // Совсем старые n-граммы, чей вес уже ничтожен, тоже уходят.
            for (table in slice.ngrams) {
                val stale = table.filterValues { entries ->
                    entries.values.all { decayed(it, now) < MIN_WEIGHT }
                }.keys.toList()
                for (key in stale) table.remove(key)
            }
        }
    }

    /** Примерный размер модели в памяти и на диске, байт. */
    private fun estimatedBytes(): Long {
        var total = 64L
        for (slice in slices.values) {
            for (word in slice.unigrams.keys) total += word.length + 24L
            for (table in slice.ngrams) {
                for ((context, entries) in table) {
                    total += context.length + 24L
                    for (word in entries.keys) total += word.length + 24L
                }
            }
            for (word in slice.pending.keys) total += word.length + 16L
        }
        return total
    }

    // --- Чтение модели --------------------------------------------------------

    /**
     * Продолжения контекста из пользовательской модели.
     *
     * Берётся самый длинный контекст, у которого есть продолжения: сначала
     * три слова, потом два, потом одно. Возвращает слово и его вес.
     *
     * Срез выбирается по типу контекста: в чатах показываются продолжения,
     * которые пользователь вводил в чатах, в заметках — свои.
     */
    fun continuations(context: List<String>, type: InputContextType): Map<String, Double> {
        if (context.isEmpty()) return emptyMap()
        ensureLoaded()
        val now = System.currentTimeMillis()
        synchronized(lock) {
            val slice = slices[type] ?: return emptyMap()
            val maxOrder = minOf(MAX_ORDER, context.size + 1)
            for (order in maxOrder downTo 2) {
                val key = context.takeLast(order - 1).joinToString(SEPARATOR)
                val entries = slice.ngrams[order - 2][key] ?: continue
                val result = LinkedHashMap<String, Double>()
                for ((word, stat) in entries) {
                    val weight = decayed(stat, now)
                    if (weight > 0.0) result[word] = weight
                }
                if (result.isNotEmpty()) return result
            }
            return emptyMap()
        }
    }

    /**
     * Слова пользователя с весом: от большего к меньшему.
     */
    fun words(type: InputContextType): List<Pair<String, Double>> {
        ensureLoaded()
        val now = System.currentTimeMillis()
        synchronized(lock) {
            val slice = slices[type] ?: return emptyList()
            val result = ArrayList<Pair<String, Double>>(slice.unigrams.size)
            for ((word, stat) in slice.unigrams) {
                val weight = decayed(stat, now)
                if (weight > 0.0) result.add(word to weight)
            }
            result.sortByDescending { it.second }
            return if (result.size > MAX_WORDS) {
                result.subList(0, MAX_WORDS).toList()
            } else {
                result
            }
        }
    }

    /**
     * Слова пользователя с заданным началом: слово и его вес.
     *
     * Словарь среза перебирается целиком, но затухание считается только для
     * подходящих слов: иначе каждая буква стоила бы тысячи лишних вычислений.
     */
    fun wordsWithPrefix(
        prefix: String,
        type: InputContextType,
        limit: Int
    ): List<Pair<String, Double>> {
        if (prefix.isEmpty()) return emptyList()
        ensureLoaded()
        val now = System.currentTimeMillis()
        synchronized(lock) {
            val slice = slices[type] ?: return emptyList()
            val result = ArrayList<Pair<String, Double>>()
            for ((word, stat) in slice.unigrams) {
                if (!word.startsWith(prefix)) continue
                val weight = decayed(stat, now)
                if (weight > 0.0) result.add(word to weight)
            }
            result.sortByDescending { it.second }
            return if (result.size > limit) {
                result.subList(0, limit).toList()
            } else {
                result
            }
        }
    }

    /** Вес слова в модели пользователя. */
    fun wordWeight(word: String, type: InputContextType): Double {
        ensureLoaded()
        val now = System.currentTimeMillis()
        val stat = synchronized(lock) { slices[type]?.unigrams?.get(word) } ?: return 0.0
        return decayed(stat, now)
    }

    /** Своё ли это слово: пользователь вводил его несколько раз. */
    fun isUserWord(word: String, type: InputContextType): Boolean =
        wordWeight(word, type) >= USER_WORD_THRESHOLD

    /**
     * Доля пользовательской модели в итоговой вероятности.
     *
     * Растёт с объёмом выученного: сначала модель почти не влияет на
     * подсказки, со временем её голос становится заметнее, но базовая
     * модель остаётся в смеси всегда. Предел доли свой у каждого типа
     * контекста: в чатах голос пользователя слышнее, чем в почте.
     */
    fun blendWeight(type: InputContextType): Double {
        val maxBlend = InputContextRules.maxBlend(type)
        if (maxBlend <= 0.0) return 0.0
        val total = synchronized(lock) { slices[type]?.events ?: 0.0 }
        if (total <= 0.0) return 0.0
        return maxBlend * (total / (total + BLEND_HALF_EVENTS))
    }

    /** Сколько слов всего обучено в срезе. */
    fun eventCount(type: InputContextType): Double =
        synchronized(lock) { slices[type]?.events ?: 0.0 }

    /** Сколько всего обучено во всех срезах. */
    fun eventCount(): Double = synchronized(lock) {
        var total = 0.0
        for (slice in slices.values) total += slice.events
        total
    }

    // --- Затухание ------------------------------------------------------------

    /**
     * Вес с учётом затухания: чем давно был ввод, тем меньше вес.
     */
    private fun decayed(stat: Stat, now: Long): Double {
        if (stat.count <= 0.0) return 0.0
        val days = (now - stat.lastSeen).coerceAtLeast(0L) / 86_400_000.0
        return stat.count * 2.0.pow(-days / HALF_LIFE_DAYS)
    }

    // --- Хранение -------------------------------------------------------------

    /** Файл модели языка. */
    fun file(): File = UserModelStore.modelFile(context, language)

    /** Читает модель с диска, если она ещё не загружена. */
    fun ensureLoaded() {
        synchronized(lock) {
            if (loaded) return
            loaded = true
            loadLocked()
        }
    }

    /**
     * Перечитывает модель, если файл изменился извне: так подхватываются
     * импорт и очистка выученного из настроек.
     *
     * Изменения не затирают то, что модель уже выучила: файл сливается с
     * моделью. Если файл удалили (очистка выученного) — модель пустеет.
     */
    fun reloadIfChanged() {
        val target = file()
        val current = stampOf(target)
        synchronized(lock) {
            if (!loaded) {
                loaded = true
                loadLocked()
                return
            }
            if (current == stamp) return
            if (!target.exists() || target.length() <= 0L) {
                Diag.i(TAG, "модель очищена — забываем выученное", "language" to language)
                clearLocked()
                stamp = current
                return
            }
            Diag.i(TAG, "модель изменилась на диске — подхватываем", "language" to language)
            try {
                DataInputStream(BufferedInputStream(target.inputStream())).use { input ->
                    mergeLocked(readModel(input))
                }
            } catch (t: Throwable) {
                Diag.e(TAG, "не удалось перечитать модель ${code(language)}", t)
            }
            stamp = current
        }
    }

    /** Пишет модель на диск. */
    fun save() {
        synchronized(lock) {
            val target = file()
            // Файл могли изменить извне (импорт): сначала подхватываем чужие
            // данные, чтобы запись их не затеряла.
            val current = stampOf(target)
            if (current != stamp && target.exists() && target.length() > 0L) {
                try {
                    DataInputStream(BufferedInputStream(target.inputStream())).use { input ->
                        mergeLocked(readModel(input))
                    }
                } catch (t: Throwable) {
                    Diag.e(TAG, "не удалось прочитать модель ${code(language)}", t)
                }
            }
            val temporary = File(target.parentFile, target.name + ".tmp")
            try {
                DataOutputStream(BufferedOutputStream(temporary.outputStream())).use { out ->
                    writeModel(out)
                }
                if (!temporary.renameTo(target)) {
                    temporary.copyTo(target, overwrite = true)
                    temporary.delete()
                }
                dirty = false
                lastSave = System.currentTimeMillis()
                stamp = stampOf(target)
            } catch (t: Throwable) {
                Diag.e(TAG, "не удалось сохранить модель ${code(language)}", t)
                temporary.delete()
            }
        }
    }

    /** Убирает из модели всё выученное. */
    fun clear() {
        synchronized(lock) {
            clearLocked()
            dirty = false
            val target = file()
            if (target.exists()) target.delete()
            stamp = stampOf(target)
        }
    }

    private fun clearLocked() {
        for (slice in slices.values) slice.clear()
        slices.clear()
    }

    private fun loadLocked() {
        val target = file()
        stamp = stampOf(target)
        if (!target.exists() || target.length() <= 0L) return
        try {
            DataInputStream(BufferedInputStream(target.inputStream())).use { input ->
                mergeLocked(readModel(input))
            }
            Diag.i(
                TAG,
                "модель загружена",
                "language" to language,
                "slices" to sizes(),
                "events" to eventCount().toInt()
            )
        } catch (t: Throwable) {
            Diag.e(TAG, "не удалось прочитать модель ${code(language)}", t)
            clearLocked()
        }
    }

    /** Сколько слов в каждом срезе: для журнала. */
    private fun sizes(): String {
        val parts = ArrayList<String>()
        for ((type, slice) in slices) {
            if (slice.isEmpty()) continue
            parts.add("${type.name.lowercase()}=${slice.unigrams.size}")
        }
        return if (parts.isEmpty()) "нет" else parts.joinToString(" ")
    }

    private fun mergeLocked(data: List<SliceData>) {
        val now = System.currentTimeMillis()
        for (sliceData in data) {
            val slice = sliceFor(sliceData.type)
            for ((word, stat) in sliceData.unigrams) {
                val existing = slice.unigrams.getOrPut(word) { Stat() }
                // Импорт приносит счётчик со своим временем: его вес считается
                // оттуда, чтобы старый импорт не стал свежим.
                existing.count = decayed(existing, now) + decayed(stat, now)
                existing.lastSeen = now
            }
            for (index in 0 until (MAX_ORDER - 1)) {
                val source = sliceData.ngrams[index]
                for ((context, entries) in source) {
                    val target = slice.ngrams[index].getOrPut(context) { HashMap() }
                    for ((word, stat) in entries) {
                        val existing = target.getOrPut(word) { Stat() }
                        existing.count = decayed(existing, now) + decayed(stat, now)
                        existing.lastSeen = now
                    }
                    trimContinuations(target, now)
                }
            }
            for ((word, stat) in sliceData.pending) {
                val existing = slice.pending.getOrPut(word) { Stat() }
                existing.count += stat.count
                existing.lastSeen = now
            }
            slice.events += sliceData.events
        }
    }

    private fun writeModel(out: DataOutputStream) {
        out.writeInt(MAGIC)
        out.writeInt(VERSION)
        out.writeInt(0)
        synchronized(lock) {
            val written = ArrayList<Pair<InputContextType, Slice>>()
            for (type in InputContextType.entries) {
                val slice = slices[type] ?: continue
                if (slice.isEmpty()) continue
                written.add(type to slice)
            }
            out.writeInt(written.size)
            for ((type, slice) in written) {
                out.writeInt(type.ordinal)
                out.writeDouble(slice.events)
                out.writeInt(slice.unigrams.size)
                for ((word, stat) in slice.unigrams) {
                    out.writeUTF(word)
                    out.writeDouble(stat.count)
                    out.writeLong(stat.lastSeen)
                }
                for (table in slice.ngrams) {
                    out.writeInt(table.size)
                    for ((context, entries) in table) {
                        out.writeUTF(context)
                        out.writeInt(entries.size)
                        for ((word, stat) in entries) {
                            out.writeUTF(word)
                            out.writeDouble(stat.count)
                            out.writeLong(stat.lastSeen)
                        }
                    }
                }
                out.writeInt(slice.pending.size)
                for ((word, stat) in slice.pending) {
                    out.writeUTF(word)
                    out.writeDouble(stat.count)
                    out.writeLong(stat.lastSeen)
                }
            }
        }
    }

    private fun readModel(input: DataInputStream): List<SliceData> {
        val magic = input.readInt()
        if (magic != MAGIC) throw IllegalStateException("модель: неверная подпись")
        val version = input.readInt()
        if (version != VERSION && version != LEGACY_VERSION) {
            throw IllegalStateException("модель: версия $version")
        }
        input.readInt()
        return if (version == LEGACY_VERSION) readLegacyModel(input) else readSlices(input)
    }

    /** Срезы нового формата: у каждого свой тип контекста. */
    private fun readSlices(input: DataInputStream): List<SliceData> {
        val sliceCount = input.readInt()
        val result = ArrayList<SliceData>(sliceCount)
        for (index in 0 until sliceCount) {
            val ordinal = input.readInt()
            val type = InputContextType.entries.getOrNull(ordinal) ?: InputContextType.OTHER
            val events = input.readDouble()
            val unigrams = HashMap<String, Stat>()
            val unigramCount = input.readInt()
            for (position in 0 until unigramCount) {
                val word = input.readUTF()
                val stat = Stat()
                stat.count = input.readDouble()
                stat.lastSeen = input.readLong()
                unigrams[word] = stat
            }
            val ngrams = arrayOfNulls<HashMap<String, HashMap<String, Stat>>>(MAX_ORDER - 1)
                .map { HashMap<String, HashMap<String, Stat>>() }
                .toTypedArray()
            for (order in 0 until (MAX_ORDER - 1)) {
                val contexts = HashMap<String, HashMap<String, Stat>>()
                val contextCount = input.readInt()
                for (position in 0 until contextCount) {
                    val context = input.readUTF()
                    val entries = HashMap<String, Stat>()
                    val continuationCount = input.readInt()
                    for (slot in 0 until continuationCount) {
                        val word = input.readUTF()
                        val stat = Stat()
                        stat.count = input.readDouble()
                        stat.lastSeen = input.readLong()
                        entries[word] = stat
                    }
                    contexts[context] = entries
                }
                ngrams[order] = contexts
            }
            val pending = HashMap<String, Stat>()
            val pendingCount = input.readInt()
            for (position in 0 until pendingCount) {
                val word = input.readUTF()
                val stat = Stat()
                stat.count = input.readDouble()
                stat.lastSeen = input.readLong()
                pending[word] = stat
            }
            result.add(SliceData(type, unigrams, ngrams, pending, events))
        }
        return result
    }

    /**
     * Модель старого формата: одна на язык, без типа контекста.
     *
     * Данные переносятся во все срезы, на которых модель учится: иначе
     * выученное до обновления было бы не видно ни в чатах, ни в заметках.
     */
    private fun readLegacyModel(input: DataInputStream): List<SliceData> {
        val events = input.readDouble()
        val unigrams = HashMap<String, Stat>()
        val unigramCount = input.readInt()
        for (index in 0 until unigramCount) {
            val word = input.readUTF()
            val stat = Stat()
            stat.count = input.readDouble()
            stat.lastSeen = input.readLong()
            unigrams[word] = stat
        }
        val ngrams = arrayOfNulls<HashMap<String, HashMap<String, Stat>>>(MAX_ORDER - 1)
            .map { HashMap<String, HashMap<String, Stat>>() }
            .toTypedArray()
        for (order in 0 until (MAX_ORDER - 1)) {
            val contexts = HashMap<String, HashMap<String, Stat>>()
            val contextCount = input.readInt()
            for (index in 0 until contextCount) {
                val context = input.readUTF()
                val entries = HashMap<String, Stat>()
                val continuationCount = input.readInt()
                for (position in 0 until continuationCount) {
                    val word = input.readUTF()
                    val stat = Stat()
                    stat.count = input.readDouble()
                    stat.lastSeen = input.readLong()
                    entries[word] = stat
                }
                contexts[context] = entries
            }
            ngrams[order] = contexts
        }
        val pending = HashMap<String, Stat>()
        val pendingCount = input.readInt()
        for (index in 0 until pendingCount) {
            val word = input.readUTF()
            val stat = Stat()
            stat.count = input.readDouble()
            stat.lastSeen = input.readLong()
            pending[word] = stat
        }
        Diag.i(TAG, "модель переносится в срезы по типу контекста", "language" to language)
        return InputContextType.LEARNING.map { type ->
            SliceData(
                type = type,
                unigrams = HashMap(unigrams),
                ngrams = Array(ngrams.size) { index -> HashMap(ngrams[index]) },
                pending = HashMap(pending),
                events = events
            )
        }
    }

    /**
     * Сливает модель из потока с текущей: импорт не затирает то, что уже
     * выучено, а добавляет к нему.
     */
    fun mergeFrom(input: InputStream): Boolean {
        ensureLoaded()
        val slices = try {
            DataInputStream(BufferedInputStream(input)).use { data -> readModel(data) }
        } catch (t: Throwable) {
            Diag.e(TAG, "не удалось разобрать модель ${code(language)}", t)
            return false
        }
        synchronized(lock) {
            mergeLocked(slices)
            dirty = true
            enforceLimit(System.currentTimeMillis())
        }
        save()
        return true
    }
}

/**
 * Файлы пользовательских моделей: где они лежат, как их выгрузить и загрузить.
 *
 * Выгрузка и загрузка идут через файл, который пользователь выбирает сам.
 * Сети нет: всё происходит на устройстве.
 */
internal object UserModelStore {

    private const val TAG = "KB"

    /** Заголовок файла выгрузки: «EKUB». */
    private const val MAGIC = 0x42554B45

    /** Версия формата выгрузки. */
    private const val VERSION = 1

    /** Максимальный размер одной модели в выгрузке. */
    private const val MAX_BLOB = 64 * 1024 * 1024

    /** Файл модели языка. */
    fun modelFile(context: Context, language: Language): File =
        File(context.filesDir, "usermodel_${UserModel.code(language)}.bin")

    /** Общий размер моделей на диске, байт. */
    fun totalSize(context: Context): Long {
        var total = 0L
        for (language in Language.entries) {
            total += modelFile(context, language).length()
        }
        return total
    }

    /** Убирает все модели: «Очистить выученное». */
    fun clear(context: Context) {
        for (language in Language.entries) {
            val file = modelFile(context, language)
            if (file.exists() && !file.delete()) {
                Diag.w(TAG, "не удалось удалить модель", "file" to file.name)
            }
        }
    }

    /**
     * Выгружает модели в поток: обе модели, один файл.
     */
    fun export(context: Context, output: OutputStream) {
        DataOutputStream(BufferedOutputStream(output)).use { out ->
            out.writeInt(MAGIC)
            out.writeInt(VERSION)
            for (language in Language.entries) {
                val blob = modelFile(context, language).let { file ->
                    if (file.exists()) file.readBytes() else ByteArray(0)
                }
                out.writeUTF(UserModel.code(language))
                out.writeInt(blob.size)
                out.write(blob)
            }
        }
    }

    /**
     * Загружает модели из потока и сливает их с уже выученным.
     *
     * @return true, если файл разобран и загружен.
     */
    fun import(context: Context, input: InputStream): Boolean {
        val loaded = ArrayList<Pair<Language, ByteArray>>()
        val ok = try {
            DataInputStream(BufferedInputStream(input)).use { data ->
                if (data.readInt() != MAGIC) return false
                val version = data.readInt()
                if (version != VERSION) return false
                for (language in Language.entries) {
                    val code = data.readUTF()
                    val size = data.readInt()
                    if (size < 0 || size > MAX_BLOB) return false
                    val blob = ByteArray(size)
                    data.readFully(blob)
                    val target = languageFor(code) ?: continue
                    loaded.add(target to blob)
                }
            }
            true
        } catch (t: Throwable) {
            Diag.e(TAG, "не удалось прочитать выгрузку", t)
            false
        }
        if (!ok) return false
        for ((language, blob) in loaded) {
            if (blob.isEmpty()) continue
            val model = UserModel(context, language)
            if (!model.mergeFrom(blob.inputStream())) return false
            Diag.i(TAG, "модель загружена из файла", "language" to language)
        }
        return true
    }

    private fun languageFor(code: String): Language? = when (code) {
        "ru" -> Language.RU
        "en" -> Language.EN
        else -> null
    }
}
