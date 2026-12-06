package com.example.emptykeyboard

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Paint
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import com.example.emptykeyboard.EmptyKeyboardService.Language
import com.example.emptykeyboard.EmptyKeyboardService.Page
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

/**
 * Минимальный бюджет на дописывание, наносекунды.
 *
 * Дописывание ищется после правок на расстоянии 1, и на холодном словаре
 * до него может не дойти времени. Этот минимум гарантирует ему место.
 */
private const val MIN_COMPLETION_BUDGET_NANOS = 400_000L

/**
 * Что делает нажатие на подсказку: заменяет слово под курсором, исправляет
 * последнее завершённое слово (после пробела), только ставит пробел —
 * последнее нужно для набранного слова, показанного в кавычках, — или
 * вставляет результат вычисления вместо набранного выражения.
 */
internal enum class SuggestionAction {
    REPLACE_CURRENT,
    REPLACE_PREVIOUS,
    INSERT_SPACE,
    INSERT_RESULT
}

/** Подсказка вместе с действием, чтобы строка подсказок знала, что заменять. */
internal data class Suggestion(
    val word: String,
    val action: SuggestionAction = SuggestionAction.REPLACE_CURRENT,
    val original: String = "",
    /** Что показать на кнопке: у набранного слова — в кавычках. */
    val label: String = word,
    /** Выделена ли кнопка: так помечается поправка в центре строки. */
    val highlighted: Boolean = false,
    /** Оценка конвейера: по ней сортируются кандидаты. */
    val score: Double = 0.0,
    /**
     * Сколько символов под курсором заменяет подсказка.
     *
     * Обычное слово заменяется целиком, а результат вычисления — только
     * самим выражением: «цена 25*4» превращается в «цена 100».
     */
    val spanLength: Int = 0
)

/**
 * Продолжение n-граммы: индекс слова словаря и его оценка.
 *
 * Оценка — частота n-граммы с множителем отката уровня (0.4 за шаг вниз
 * по лестнице Stupid Backoff).
 */
internal data class NgramContinuation(val index: Int, val score: Double)

/**
 * Пул продолжений контекста и уровень n-граммы, на котором они найдены.
 *
 * Уровень нужен для «ё»: два написания одного слова («все» и «всё»)
 * сравниваются на одном уровне, иначе сравнение бессмысленно.
 */
internal class NgramPool(
    val level: Int,
    val entries: List<NgramContinuation>
) {

    /**
     * Оценка слова в пуле.
     *
     * Слова, которого в пуле нет, оценивается по последнему слову пула:
     * частота слова, которого в пуле нет, не больше частоты последнего
     * слова пула. Это верхняя граница, и сравнение с ней получается строгим.
     */
    fun scoreOf(index: Int): Double {
        if (entries.isEmpty()) return 0.0
        for (entry in entries) {
            if (entry.index == index) return entry.score
        }
        return entries[entries.size - 1].score
    }

    /**
     * Оценка слова, которое есть в пуле.
     *
     * В отличие от [scoreOf] слова, которого в пуле нет, оценку не имеет:
     * корпус не предлагал это слово, и весить ему нечего.
     */
    fun scoreIfPresent(index: Int): Double {
        for (entry in entries) {
            if (entry.index == index) return entry.score
        }
        return 0.0
    }
}

/**
 * Восстановление «ё» по словарю и контексту.
 *
 * [gain] — насколько вариант с «ё» вероятнее набранного слова в логарифмах:
 * по нему конвейер решает, показать подсказку или заменить слово по пробелу.
 */
internal class YoRestoration(
    val word: String,
    val gain: Double,
    val frequency: Double,
    val contextScore: Double
)

/**
 * Восстановление «ё» по словарю и контексту — без модели пользователя.
 *
 * Правила простые и строгие:
 *
 *  * слова в словаре нет — вариант с «ё» очевидное восстановление;
 *  * оба написания в словаре — решает корпус: вариант с «ё» должен
 *    встречаться в этом контексте в несколько раз чаще набранного.
 *
 * Без такого перевеса слово не трогаем: «все» и «всё» — разные слова, и
 * угадывать без явного контекста нельзя. Поэтому «перемена» остаётся
 * «переменой», а «все» становится «всё» только там, где корпус говорит
 * об этом однозначно.
 */
internal fun restoreYoWord(
    typed: String,
    dictionary: WordDictionary,
    pool: NgramPool
): YoRestoration? {
    if (typed.length < SuggestionEngine.TYPO_MIN_LENGTH) return null
    if ('ё' in typed || 'е' !in typed) return null
    if (!dictionary.isReady) return null
    val typedIndex = dictionary.exactIndex(typed)
    val variants = yoVariantsOf(typed, dictionary)
    if (variants.isEmpty()) return null
    val typedContext = if (typedIndex >= 0) pool.scoreOf(typedIndex) else 0.0
    var bestWord = ""
    var bestGain = Double.NEGATIVE_INFINITY
    var bestFrequency = 0.0
    var bestContext = 0.0
    for (variant in variants) {
        val index = dictionary.exactIndex(variant)
        if (index < 0) continue
        val context = pool.scoreOf(index)
        val frequency = dictionary.frequencyAt(index).toDouble()
        val gain: Double
        if (typedIndex < 0) {
            // Слова нет в словаре: вариант с «ё» — очевидное восстановление.
            gain = SuggestionEngine.YO_MISSING_WORD_BONUS + ln(frequency + 1.0)
        } else {
            // Оба написания словарные: нужен явный перевес корпуса.
            if (context <= 0.0) continue
            if (typedContext <= 0.0) continue
            val ratio = context / typedContext
            if (ratio < SuggestionEngine.YO_CONTEXT_RATIO) continue
            gain = ln(ratio)
        }
        val better = gain > bestGain ||
            (gain == bestGain && context > bestContext) ||
            (gain == bestGain && context == bestContext && frequency > bestFrequency)
        if (better) {
            bestWord = variant
            bestGain = gain
            bestFrequency = frequency
            bestContext = context
        }
    }
    if (bestWord.isEmpty()) return null
    return YoRestoration(bestWord, bestGain, bestFrequency, bestContext)
}

/**
 * Рабочее пространство расстояния Дамерау-Левенштейна.
 *
 * Массивы переиспользуются внутри одного поиска: на каждое сравнение новые
 * массивы не нужны, а создание массивов дороже самого сравнения.
 */
internal class DistanceWorkspace(var columns: Int) {
    var previousPrevious = IntArray(columns)
    var previous = IntArray(columns)
    var current = IntArray(columns)
}

/**
 * Правка опечатки, найденная по словарю.
 *
 * [completion] — слово не само по себе опечатка, а начало более длинного
 * слова: «првив» — это «привет», набранное с опечаткой в начале и без хвоста.
 */
internal data class DictionaryCorrection(
    val word: String,
    val distance: Int,
    val frequency: Double,
    val completion: Boolean = false
)

/**
 * Правки опечаток по словарю: слова на расстоянии 1–2 от набранного.
 *
 * Чистая часть поиска: словарь, расстояние и частота. Без модели
 * пользователя и без настроек подсказок — поэтому проверяется в юнит-тестах
 * на JVM.
 *
 * Поиск идёт по префиксам и длине: сначала слова на расстоянии 1 точным
 * поиском, затем слова на расстоянии 2 по диапазонам префиксов словаря.
 * Все слова словаря при этом не перебираются, а сам поиск ограничен
 * бюджетом времени: он идёт после каждой буквы, и долгий поиск
 * исправлений задерживает подсказки.
 *
 * Отдельно ищутся дописывания: слова, которые начинаются с почти
 * набранного, — так находится «привет» для «првив».
 */
internal fun dictionaryCorrections(
    dictionary: WordDictionary,
    typed: String,
    alphabet: String,
    limit: Int,
    deadlineNanos: Long,
    seedLimit: Int,
    scanLimit: Int
): List<DictionaryCorrection> {
    if (typed.length < 2 || !dictionary.isReady) return emptyList()
    val result = LinkedHashMap<String, DictionaryCorrection>()
    val workspace = DistanceWorkspace(typed.length + 1)

    // Дописывание получает свою часть бюджета: четверть, но не меньше
    // минимума. Иначе на холодном словаре «привет» для «првив» просто не
    // успел бы найтись.
    val total = (deadlineNanos - System.nanoTime()).coerceAtLeast(0L)
    val completionBudget = (total / 4).coerceAtLeast(MIN_COMPLETION_BUDGET_NANOS)

    // Расстояние 1: замены, вставки, удаления и перестановки соседних букв.
    for (candidate in editVariantsOf(typed, alphabet)) {
        val index = dictionary.exactIndex(candidate)
        if (index < 0) continue
        val existing = result[candidate]
        if (existing != null && existing.distance <= 1) continue
        result[candidate] = DictionaryCorrection(
            candidate,
            1,
            dictionary.frequencyAt(index).toDouble()
        )
    }

    // Дописывание: слова, которые начинаются с почти набранного.
    // Пользователь опечатался в начале слова и не дописал его: «првив» —
    // это «привет». Берётся самое частое слово такого рода, и только когда
    // почти набранное слово редкое: если «мог» — обычное слово, то «могут»
    // никто не имел в виду.
    //
    // Дописывание идёт сразу после правок на расстоянии 1: они и есть те
    // слова, с которых начинается более длинное. И оно расширяет поиск ровно
    // на одну правку: до всего слова по-прежнему не больше трёх, иначе из
    // «прв» получилось бы «просто».
    val nearMisses = result.values
        .filter { it.distance == 1 && it.frequency > 0.0 }
        .sortedByDescending { it.frequency }
        .take(SuggestionEngine.COMPLETION_NEAR_LIMIT)
    val completionDeadline = System.nanoTime() + completionBudget
    for (near in nearMisses) {
        if (System.nanoTime() > completionDeadline) break
        val range = dictionary.rangeForPrefix(near.word)
        if (range[1] <= range[0]) continue
        val top = dictionary.topBySummary(range[0], range[1], SuggestionEngine.COMPLETION_SCAN_LIMIT)
        for (entry in top) {
            val word = dictionary.wordAt(entry.index) ?: continue
            if (word.length <= typed.length) continue
            if (result.containsKey(word)) continue
            val frequency = entry.frequency.toDouble()
            if (frequency < near.frequency * SuggestionEngine.COMPLETION_FREQUENCY_RATIO) continue
            val distance = damerauLevenshteinAtMost(
                typed, word, SuggestionEngine.COMPLETION_MAX_DISTANCE, workspace
            )
            if (distance > SuggestionEngine.COMPLETION_MAX_DISTANCE) continue
            result[word] = DictionaryCorrection(word, 1, frequency, completion = true)
            break
        }
    }

    // Расстояние 2: слова, начинающиеся с изменённого префикса.
    // Точные короткие префиксы ловят ошибки в начале слова, а варианты
    // с одной правкой — ошибку в префиксе плюс вторую правку в хвосте.
    val prefixLength = minOf(
        (typed.length - limit).coerceAtLeast(1),
        SuggestionEngine.CORRECTION_PREFIX_LIMIT
    )
    for (length in prefixLength downTo 1) {
        if (System.nanoTime() > deadlineNanos) break
        scanCorrectionPrefix(
            dictionary, typed.substring(0, length), typed, limit, scanLimit,
            workspace, deadlineNanos, result
        )
    }
    val prefix = typed.substring(0, prefixLength)
    var seeds = 0
    for (seed in oneEditPrefixesOf(prefix, alphabet, seedLimit)) {
        if (seeds++ >= seedLimit) break
        if (System.nanoTime() > deadlineNanos) break
        scanCorrectionPrefix(
            dictionary, seed, typed, limit, scanLimit, workspace, deadlineNanos, result
        )
    }
    return result.values.toList()
}

/**
 * Варианты префикса с одной правкой: ими ищутся исправления на расстоянии 2.
 *
 * Порядок вариантов — по вероятности: удаление и перестановка букв идут
 * первыми, потом замена буквы, потом вставка. Число вариантов ограничено:
 * поиск идёт после каждой буквы.
 */
internal fun oneEditPrefixesOf(prefix: String, alphabet: String, limit: Int): List<String> {
    val variants = editVariantsOf(prefix, alphabet)
    if (variants.size <= limit) return variants
    return variants.take(limit)
}

/**
 * Слова из диапазона префикса, подходящие по длине и расстоянию.
 *
 * Кандидаты берутся из сводки блоков: в ней четыре самых частотных слова
 * каждого блока. Разбирать блоки целиком здесь незачем — блок даёт те же
 * лучшие слова, а разбор стоит дороже.
 */
private fun scanCorrectionPrefix(
    dictionary: WordDictionary,
    seed: String,
    typed: String,
    limit: Int,
    scanLimit: Int,
    workspace: DistanceWorkspace,
    deadlineNanos: Long,
    out: MutableMap<String, DictionaryCorrection>
) {
    if (seed.isEmpty()) return
    val range = dictionary.rangeForPrefix(seed)
    if (range[1] <= range[0]) return
    val entries = dictionary.topBySummary(range[0], range[1], scanLimit)
    for (entry in entries) {
        if (System.nanoTime() > deadlineNanos) return
        val word = dictionary.wordAt(entry.index) ?: continue
        if (kotlin.math.abs(word.length - typed.length) > limit) continue
        val distance = damerauLevenshteinAtMost(typed, word, limit, workspace)
        if (distance <= limit) {
            val existing = out[word]
            if (existing != null && existing.distance <= distance) continue
            out[word] = DictionaryCorrection(word, distance, entry.frequency.toDouble())
        }
    }
}

/**
 * Все слова на расстоянии 1 от набранного: удаление, вставка, замена и
 * перестановка соседних букв.
 */
internal fun editVariantsOf(word: String, alphabet: String): List<String> {
    val result = LinkedHashSet<String>()
    for (index in word.indices) {
        result.add(word.removeRange(index, index + 1))
    }
    for (index in 0 until word.length - 1) {
        if (word[index] != word[index + 1]) {
            result.add(
                word.substring(0, index) +
                    word[index + 1] + word[index] +
                    word.substring(index + 2)
            )
        }
    }
    for (index in word.indices) {
        for (char in alphabet) {
            if (char == word[index]) continue
            result.add(word.substring(0, index) + char + word.substring(index + 1))
        }
    }
    for (index in 0..word.length) {
        for (char in alphabet) {
            result.add(word.substring(0, index) + char + word.substring(index))
        }
    }
    return result.toList()
}

/**
 * Расстояние Дамерау-Левенштейна, но не больше [limit] (иначе [limit] + 1).
 *
 * Учитываются замена, вставка, удаление и перестановка соседних букв.
 * Ограничение позволяет останавливать расчёт рано, а рабочее пространство
 * — не создавать массивы на каждое сравнение.
 */
internal fun damerauLevenshteinAtMost(
    first: String,
    second: String,
    limit: Int,
    workspace: DistanceWorkspace
): Int {
    if (abs(first.length - second.length) > limit) return limit + 1
    if (first == second) return 0
    val columns = second.length + 1
    if (workspace.columns < columns) {
        workspace.columns = columns
        workspace.previousPrevious = IntArray(columns)
        workspace.previous = IntArray(columns)
        workspace.current = IntArray(columns)
    }
    var previousPrevious = workspace.previousPrevious
    var previous = workspace.previous
    var current = workspace.current
    for (index in 0 until columns) {
        previous[index] = index
        previousPrevious[index] = index
    }
    for (row in 1..first.length) {
        current[0] = row
        var rowMinimum = current[0]
        for (column in 1..second.length) {
            val cost = if (first[row - 1] == second[column - 1]) 0 else 1
            var value = minOf(
                previous[column] + 1,
                current[column - 1] + 1,
                previous[column - 1] + cost
            )
            if (row > 1 && column > 1 &&
                first[row - 1] == second[column - 2] &&
                first[row - 2] == second[column - 1]
            ) {
                value = minOf(value, previousPrevious[column - 2] + 1)
            }
            current[column] = value
            if (value < rowMinimum) rowMinimum = value
        }
        if (rowMinimum > limit) return limit + 1
        val recycled = previousPrevious
        previousPrevious = previous
        previous = current
        current = recycled
    }
    workspace.previousPrevious = previousPrevious
    workspace.previous = previous
    workspace.current = current
    return if (previous[second.length] <= limit) previous[second.length] else limit + 1
}

/**
 * Варианты слова с «ё», которые есть в словаре.
 *
 * Проверяются только замены «е» на «ё» в уже набранном слове. Число
 * вариантов ограничено: в русском слове «ё» одна или две, а перебор всех
 * сочетаний дорог — он идёт после каждой буквы.
 */
internal fun yoVariantsOf(word: String, dictionary: WordDictionary): List<String> {
    if (word.length < SuggestionEngine.TYPO_MIN_LENGTH || word.length > 32) return emptyList()
    if ('ё' in word || 'е' !in word) return emptyList()
    val positions = ArrayList<Int>(SuggestionEngine.YO_VARIANT_POSITIONS)
    for (index in word.indices) {
        if (word[index] == 'е') {
            positions.add(index)
            if (positions.size == SuggestionEngine.YO_VARIANT_POSITIONS) break
        }
    }
    if (positions.isEmpty()) return emptyList()
    val result = ArrayList<String>(4)
    // Одна «ё»: обычный случай.
    for (position in positions) {
        val variant = word.substring(0, position) + 'ё' + word.substring(position + 1)
        if (dictionary.exactIndex(variant) >= 0) result.add(variant)
    }
    // Две «ё»: только у коротких слов, иначе вариантов слишком много.
    if (positions.size <= SuggestionEngine.YO_DOUBLE_POSITIONS && word.length <= 12) {
        for (first in positions.indices) {
            for (second in first + 1 until positions.size) {
                val variant = word.substring(0, positions[first]) + 'ё' +
                    word.substring(positions[first] + 1, positions[second]) + 'ё' +
                    word.substring(positions[second] + 1)
                if (dictionary.exactIndex(variant) >= 0) result.add(variant)
            }
        }
    }
    return result
}

/**
 * Движок подсказок: словарь, частотность слов, n-граммы, обучение и данные
 * для конвейера подсказок.
 *
 * Словарь лежит в assets в бинарном виде и читается через `WordDictionary`:
 * файл отображается в память, в куче целиком не лежит. Подготовка словаря
 * идёт в фоне, поэтому ввод букв не ждёт загрузки.
 *
 * Сам расчёт подсказок живёт в `SuggestionPipeline`: движок отдаёт конвейеру
 * источники кандидатов (словарь, n-граммы корпуса, нейросеть, пользовательскую
 * модель, поправки опечаток, исправление по попаданиям), а конвейер оценивает
 * их одной логлинейной смесью, раскладывает по трём слотам и решает, стоит ли
 * поправить слово по пробелу.
 *
 * Обучение живёт отдельно для русского и английского, идёт фразами на
 * границе предложения (пробел, точка, Enter) и в фоне. В полях паролей и
 * номеров карт, при выключенных подсказках и в приватном режиме обучение
 * не ведётся вовсе. Записи затухают со временем: недавние вводы весят
 * больше. Слов, которых нет в словаре, в словарь пользователя попадают
 * только после нескольких вводов.
 */
internal class SuggestionEngine(internal val service: EmptyKeyboardService) {

    companion object {
        /** Сколько кандидатов берётся из словаря, чтобы отфильтровать нецензурные. */
        const val CANDIDATE_LIMIT = 12

        /** Вес одного выученного ввода: поднимает слово над словарными. */
        const val LEARN_WEIGHT = 4_000_000.0

        /** Минимальная длина слова, для которого ищется исправление. */
        const val TYPO_MIN_LENGTH = 2

        /** Максимальное расстояние Дамерау-Левенштейна для исправления. */
        const val MAX_CORRECTION_DISTANCE = 2

        /** Сколько исправлений максимум берём из одного префикса словаря. */
        const val CORRECTION_SCAN_LIMIT = 12

        /** Длиннее этого префикс при поиске исправлений не наращиваем. */
        const val CORRECTION_PREFIX_LIMIT = 10

        /**
         * Сколько вариантов префикса перебирается за один поиск исправлений.
         *
         * Поиск идёт после каждой буквы, поэтому вариантов немного: чаще
         * всего опечатка — это одна замена в начале слова.
         */
        const val CORRECTION_SEED_LIMIT = 160

        /**
         * Бюджет поиска исправлений по словарю, миллисекунды.
         *
         * Поиск идёт в фоне, но задерживает подсказки: без предела он
         * съедал бы всё время конвейера.
         */
        const val CORRECTION_BUDGET_MS = 3L

        /** Бонус за расстояние 1: близкое слово важнее далёкого. */
        const val DISTANCE_ONE_BONUS = 3_000_000.0

        /** Бонус за расстояние 2: всё ещё исправление, но слабее. */
        const val DISTANCE_TWO_BONUS = 700_000.0

        /** Бонус за замену буквы на соседнюю клавишу: «ы» вместо «в», «о» вместо «л». */
        const val NEIGHBOR_KEY_BONUS = 800_000.0

        /** Сколько слов пользователя проверяется на опечатку за раз. */
        const val CORRECTION_USER_SCAN_LIMIT = 400

        /**
         * Во сколько раз исправление должно быть чаще набранного слова,
         * чтобы его предложили.
         *
         * Настоящее слово словаря обычно не трогают: «код» — это «код», а не
         * «кода». Но опечатки вроде «првиет» или «здраствуйте» в словаре
         * есть, и встречаются они копейки раз: частота правильного слова в
         * сотни раз выше.
         */
        const val CORRECTION_FREQUENCY_RATIO = 20.0

        /**
         * Частота, ниже которой слово словаря считается редким.
         *
         * Редкое слово — это и опечатка, и редкое литературное слово; различить
         * их можно только по частоте правильного варианта.
         */
        const val RARE_WORD_FREQUENCY = 1000.0

        /**
         * Во сколько раз дописанное слово должно быть чаще почти набранного.
         *
         * «Прив» — редкое начало слова, и «привет» в сотни раз чаще: значит
         * пользователь хотел именно «привет». А «мог» — обычное слово, и
         * «могут» никто не имел в виду.
         */
        const val COMPLETION_FREQUENCY_RATIO = 50.0

        /**
         * Сколько почти набранных слов дописывается до конца.
         *
         * Дописывание идёт по самым частым из найденных правок: остальные
         * почти набранные слова редки и ничего не дописывают.
         */
        const val COMPLETION_NEAR_LIMIT = 4

        /** Сколько слов берётся из диапазона дописывания. */
        const val COMPLETION_SCAN_LIMIT = 4

        /**
         * Сколько правок допускается до дописанного слова целиком.
         *
         * Дописывание расширяет поиск ровно на одну правку: до начала слова
         * одна, до всего слова — три. Иначе из «прв» получилось бы «просто».
         */
        const val COMPLETION_MAX_DISTANCE = 3
        // --- Шумовой канал ----------------------------------------------------

        /** Ширина луча поиска по бору: сколько вариантов держим на шаге. */
        const val TOUCH_BEAM_WIDTH = 32

        /** Сколько детей может быть у узла: размер букв раскладки. */
        const val TOUCH_MAX_CHILDREN = 34

        /** Сколько состояний помещается в буферы луча. */
        const val TOUCH_BEAM_CAPACITY = TOUCH_BEAM_WIDTH * (2 * TOUCH_MAX_CHILDREN + 2)

        /** Максимальная длина слова в лучевом поиске. */
        const val TOUCH_MAX_WORD_LENGTH = 24

        /** Сколько слов берём в бор: частотная верхушка словаря. */
        const val TOUCH_TRIE_WORDS = 12000

        /** Бюджет лучевого поиска: общий бюджет конвейера — 20 мс. */
        const val TOUCH_SEARCH_BUDGET_MS = SuggestionConfig.TOUCH_BUDGET_MS

        /** Стоимость пропущенной буквы: палец не попал по клавише. */
        const val TOUCH_MISSING_LETTER_COST = 5.5

        /** Стоимость лишнего нажатия: клавиша задета случайно. */
        const val TOUCH_EXTRA_PRESS_COST = 5.5

        /** Скидка за перестановку соседних букв: промах один, а не два. */
        const val TOUCH_TRANSPOSE_DISCOUNT = 1.6

        /** Сколько пропущенных букв допускается в слове. */
        const val TOUCH_MAX_MISSING_LETTERS = 2

        /** Сколько лишних нажатий допускается в слове. */
        const val TOUCH_MAX_EXTRA_PRESSES = 2

        /** Минимальная длина слова, для которого ищется исправление по касаниям. */
        const val TOUCH_MIN_WORD_LENGTH = 2

        /**
         * Насколько лучше кандидат должен быть, чтобы исправить слово.
         *
         * Порог считается в логарифмах вероятности: 2 — это примерно в семь
         * раз большая вероятность. Настраивается в настройках.
         */
        const val TOUCH_CORRECTION_THRESHOLD = 2.0

        /** Порог по умолчанию в десятых долях: 20 — это 2.0 логарифма. */
        const val DEFAULT_TOUCH_THRESHOLD_TENTHS = 20

        /** Доля слова пользователя в оценке: своё слово чуть лучше словаря. */
        const val USER_WORD_SCALE = 0.25

        /** Штраф отката Stupid Backoff: биграмма весит как триграмма × 0.4. */
        const val BIGRAM_BACKOFF = 0.4

        /** Частота слова без n-грамм: частота × 0.16 (= 0.4²). */
        const val UNIGRAM_BACKOFF = 0.16

        /** Сколько продолжений n-граммы читается из файла после поиска. */
        const val NGRAM_CANDIDATE_LIMIT = 20

        /** Сколько позиций с «е» перебирается при восстановлении «ё». */
        const val YO_VARIANT_POSITIONS = 6

        /** Сколько позиций с «е» перебирается, если ищутся две «ё». */
        const val YO_DOUBLE_POSITIONS = 4

        /**
         * Во сколько раз вариант с «ё» должен быть вероятнее по контексту,
         * чтобы движок предложил его вместо набранного слова.
         *
         * Порог высокий: «все» и «всё» — разные слова, и угадывать без
         * явного контекста нельзя. Перевес в три раза означает, что корпус
         * в этом контексте пишет слово с «ё» заметно чаще.
         */
        const val YO_CONTEXT_RATIO = 3.0

        /** Насколько уверенно слово без «ё» должно отсутствовать в словаре. */
        const val YO_MISSING_WORD_BONUS = 2.0

        /** Конец предложения: после него контекст n-грамм сбрасывается. */
        const val SENTENCE_END = ".!?…\n"

        private const val RU_ALPHABET = "абвгдеёжзийклмнопрстуфхцчшщъыьэюя"
        private const val EN_ALPHABET = "abcdefghijklmnopqrstuvwxyz"

        /** Раскладки теми же рядами, что и на клавиатуре: по ним считаются соседние клавиши. */
        private val RU_KEY_ROWS = listOf(
            "йцукенгшщзх",
            "фывапролджэ",
            "ячсмитьбю"
        )
        private val EN_KEY_ROWS = listOf(
            "qwertyuiop",
            "asdfghjkl",
            "zxcvbnm"
        )

        private val RU_KEY_NEIGHBORS: Map<Char, Set<Char>> by lazy {
            val result = buildKeyNeighbors(RU_KEY_ROWS).mapValues { it.value.toMutableSet() }.toMutableMap()
            result.getOrPut('ё') { mutableSetOf() }.add('е')
            result.getOrPut('е') { mutableSetOf() }.add('ё')
            result
        }
        private val EN_KEY_NEIGHBORS: Map<Char, Set<Char>> by lazy {
            buildKeyNeighbors(EN_KEY_ROWS)
        }

        private fun buildKeyNeighbors(rows: List<String>): Map<Char, Set<Char>> {
            val result = mutableMapOf<Char, MutableSet<Char>>()
            fun link(first: Char, second: Char) {
                result.getOrPut(first) { mutableSetOf() }.add(second)
                result.getOrPut(second) { mutableSetOf() }.add(first)
            }
            for ((rowIndex, row) in rows.withIndex()) {
                for (index in row.indices) {
                    if (index + 1 < row.length) link(row[index], row[index + 1])
                    val next = rows.getOrNull(rowIndex + 1) ?: continue
                    val from = (index - 1).coerceAtLeast(0)
                    val to = (index + 1).coerceAtMost(next.lastIndex)
                    for (other in from..to) link(row[index], next[other])
                }
            }
            return result
        }

        /**
         * Старое обучение лежало в настройках: теперь его ведёт пользовательская
         * модель, поэтому старые записи вычищаются, а не переносятся.
         */
        private val LEGACY_LEARNING_PREFIXES = listOf(
            "uw_", "ub_", "ut_", "up_", "w_", "b_"
        )

        /** Счётчик очистки обучения: по нему движок понимает, что данные сбросили. */
        private const val EPOCH_KEY = "learn_epoch"

        /** Флаг: старое обучение из настроек уже вычищено. */
        private const val MIGRATED_KEY = "user_model_migrated"

        /**
         * Убирает всё выученное: файлы пользовательской модели и старое
         * обучение из настроек. Словарь при этом не трогаем.
         */
        fun clearLearnedData(context: Context, prefs: SharedPreferences) {
            UserModelStore.clear(context)
            val editor = prefs.edit()
            for (key in prefs.all.keys) {
                val isLearning = LEGACY_LEARNING_PREFIXES.any { key.startsWith(it) }
                if (isLearning) editor.remove(key)
            }
            editor.putLong(EPOCH_KEY, prefs.getLong(EPOCH_KEY, 0L) + 1L).apply()
        }
    }

    /** Кандидат-исправление: слово, расстояние, частота и совпадения соседних клавиш. */
    internal class Correction(
        val word: String,
        val distance: Int,
        val frequency: Double,
        val learnWeight: Double,
        val neighborMatches: Int
    ) {
        val rating: Double
            get() = frequency +
                (if (distance == 1) DISTANCE_ONE_BONUS else DISTANCE_TWO_BONUS) +
                LEARN_WEIGHT * learnWeight +
                neighborMatches * NEIGHBOR_KEY_BONUS
    }

    /**
     * Бинарные n-граммы корпуса: топ-биграммы, триграммы и квадрирграммы
     * OpenSubtitles (собирает tools/build_lm.py, источник и лицензия —
     * в assets/ATTRIBUTION.md).
     *
     * Слова в n-граммах заданы индексами слов словаря dict_*.bin, поэтому
     * файл компактный. Как и словарь, он лежит в приложении сжатым
     * (assets/ngrams_*.bin.br), один раз распаковывается во внутренний
     * каталог и отображается в память, читаются только нужные записи.
     *
     * Файл отсортирован по индексам первых слов n-грамм, а внутри группы
     * с одинаковым первым словом (у триграмм — двумя первыми, у
     * квадрирграмм — тремя) продолжения лежат по убыванию частоты. Бинарный
     * поиск находит группу, а её начало — самые частые продолжения,
     * поэтому читаются первые записи, а не вся группа.
     */
    internal class NgramStore {

        companion object {
            private const val TAG = "KB"
            private const val MAGIC = 0x474E4B45 // "EKNG" в little-endian
            private const val FORMAT_VERSION = 2
            private const val BIGRAM_ENTRY = 12
            private const val TRIGRAM_ENTRY = 16
            private const val QUADGRAM_ENTRY = 20

            /** Файлы n-грамм в assets. */
            const val ASSET_RU = "ngrams_ru.bin"
            const val ASSET_EN = "ngrams_en.bin"
        }

        private val lock = Any()
        private var mapped: MappedByteBuffer? = null
        private var handle: RandomAccessFile? = null

        private var dictionaryWords = 0
        private var bigramCount = 0
        private var trigramCount = 0
        private var quadgramCount = 0
        private var bigramOffset = 0
        private var trigramOffset = 0
        private var quadgramOffset = 0

        val isReady: Boolean
            get() = mapped != null

        /**
         * Готовит n-граммы к работе: распаковывает сжатый asset во внутренний
         * каталог и отображает файл в память. Сверяется число слов со
         * словарём: индексы слов имеют смысл только для того же словаря.
         *
         * Распаковка идёт в фоне: ввод букв её не ждёт.
         */
        fun open(context: Context, assetName: String, dictionary: WordDictionary): Boolean {
            if (mapped != null) return true
            if (!dictionary.isReady) return false
            return try {
                val target = AssetPack.prepare(context, assetName) ?: return false
                openFile(target, dictionary)
            } catch (t: Throwable) {
                Diag.e(TAG, "не удалось открыть n-граммы", t, "asset" to assetName)
                close()
                false
            }
        }

        /**
         * Открывает готовый файл n-грамм: отображает его в память.
         *
         * Так файл открывается в юнит-тестах на JVM, где assets приложения
         * недоступны, а файл лежит рядом с исходниками.
         */
        fun openFile(file: File, dictionary: WordDictionary): Boolean {
            if (mapped != null) return true
            if (!dictionary.isReady) return false
            return try {
                val handle = RandomAccessFile(file, "r")
                val channel = handle.channel
                val buffer = channel.map(FileChannel.MapMode.READ_ONLY, 0L, channel.size())
                buffer.order(ByteOrder.LITTLE_ENDIAN)
                readHeader(buffer)
                if (dictionaryWords != dictionary.wordCount) {
                    throw IllegalStateException(
                        "n-граммы ${file.name} не совпадают со словарём: " +
                            "$dictionaryWords слов против ${dictionary.wordCount}"
                    )
                }
                mapped = buffer
                this.handle = handle
                Diag.i(
                    TAG,
                    "n-граммы готовы",
                    "file" to file.name,
                    "bigrams" to bigramCount,
                    "trigrams" to trigramCount,
                    "quadgrams" to quadgramCount
                )
                true
            } catch (t: Throwable) {
                Diag.e(TAG, "не удалось открыть n-граммы", t, "file" to file.name)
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
        }

        /**
         * Лучшие продолжения биграммы: индексы слов словаря и их частоты.
         */
        fun bigramsAfter(wordId: Int): List<DictionaryWord> {
            val buffer = mapped ?: return emptyList()
            if (wordId < 0 || bigramCount == 0) return emptyList()
            return synchronized(lock) {
                var index = bigramLowerBound(wordId)
                val result = ArrayList<DictionaryWord>()
                while (index < bigramCount && result.size < NGRAM_CANDIDATE_LIMIT) {
                    val base = bigramOffset + index * BIGRAM_ENTRY
                    if (buffer.getInt(base) != wordId) break
                    result.add(DictionaryWord(buffer.getInt(base + 4), buffer.getInt(base + 8)))
                    index++
                }
                result
            }
        }

        /**
         * Лучшие продолжения триграммы по двум последним словам.
         */
        fun trigramsAfter(firstId: Int, secondId: Int): List<DictionaryWord> {
            val buffer = mapped ?: return emptyList()
            if (firstId < 0 || secondId < 0 || trigramCount == 0) return emptyList()
            return synchronized(lock) {
                var index = trigramLowerBound(firstId, secondId)
                val result = ArrayList<DictionaryWord>()
                while (index < trigramCount && result.size < NGRAM_CANDIDATE_LIMIT) {
                    val base = trigramOffset + index * TRIGRAM_ENTRY
                    if (buffer.getInt(base) != firstId) break
                    if (buffer.getInt(base + 4) != secondId) break
                    result.add(DictionaryWord(buffer.getInt(base + 8), buffer.getInt(base + 12)))
                    index++
                }
                result
            }
        }

        /**
         * Лучшие продолжения квадрирграммы по трём последним словам.
         */
        fun quadrigramsAfter(firstId: Int, secondId: Int, thirdId: Int): List<DictionaryWord> {
            val buffer = mapped ?: return emptyList()
            if (firstId < 0 || secondId < 0 || thirdId < 0 || quadgramCount == 0) {
                return emptyList()
            }
            return synchronized(lock) {
                var index = quadgramLowerBound(firstId, secondId, thirdId)
                val result = ArrayList<DictionaryWord>()
                while (index < quadgramCount && result.size < NGRAM_CANDIDATE_LIMIT) {
                    val base = quadgramOffset + index * QUADGRAM_ENTRY
                    if (buffer.getInt(base) != firstId) break
                    if (buffer.getInt(base + 4) != secondId) break
                    if (buffer.getInt(base + 8) != thirdId) break
                    result.add(DictionaryWord(buffer.getInt(base + 12), buffer.getInt(base + 16)))
                    index++
                }
                result
            }
        }

        /**
         * Продолжения контекста по лестнице Stupid Backoff.
         *
         * Продолжения берутся из самой длинной n-граммы, у которой они есть:
         * квадриграммы по трём последним словам, триграммы по двум, биграммы
         * по одному. Каждый откат на уровень ниже умножает оценку на 0.4.
         *
         * Уровень, недоступный для слов контекста (слова нет в словаре), из
         * лестницы выпадает: следующая за ним n-грамма становится верхней и
         * оценивается без штрафа.
         *
         * Вместе с продолжениями возвращается уровень, на котором они
         * найдены: два написания одного слова («все» и «всё») сравниваются
         * на одном уровне, иначе сравнение бессмысленно.
         */
        fun continuations(firstId: Int, secondId: Int, thirdId: Int): NgramPool {
            val buffer = mapped ?: return NgramPool(0, emptyList())
            if (thirdId < 0) return NgramPool(0, emptyList())
            if (secondId >= 0 && firstId >= 0) {
                // Контекст из трёх слов: квадриграммы, откат на триграммы
                // и биграммы.
                val quad = quadrigramsAfter(firstId, secondId, thirdId)
                if (quad.isNotEmpty()) return pool(4, quad, 1.0)
                val tri = trigramsAfter(secondId, thirdId)
                if (tri.isNotEmpty()) return pool(3, tri, BIGRAM_BACKOFF)
                val bi = bigramsAfter(thirdId)
                if (bi.isNotEmpty()) return pool(2, bi, UNIGRAM_BACKOFF)
                return NgramPool(0, emptyList())
            }
            if (secondId >= 0) {
                // Контекст из двух слов: триграммы, откат на биграммы.
                val tri = trigramsAfter(secondId, thirdId)
                if (tri.isNotEmpty()) return pool(3, tri, 1.0)
                val bi = bigramsAfter(thirdId)
                if (bi.isNotEmpty()) return pool(2, bi, BIGRAM_BACKOFF)
                return NgramPool(0, emptyList())
            }
            // Контекст из одного слова: биграммы.
            val bi = bigramsAfter(thirdId)
            if (bi.isNotEmpty()) return pool(2, bi, 1.0)
            return NgramPool(0, emptyList())
        }

        /** Пул продолжений: оценки с множителем отката уровня. */
        private fun pool(level: Int, entries: List<DictionaryWord>, scale: Double): NgramPool {
            val result = ArrayList<NgramContinuation>(entries.size)
            for (entry in entries) {
                result.add(NgramContinuation(entry.index, scale * entry.frequency))
            }
            return NgramPool(level, result)
        }

        /** Первый индекс биграммы, начинающейся не раньше заданного слова. */
        private fun bigramLowerBound(wordId: Int): Int {
            val buffer = mapped ?: return 0
            var low = 0
            var high = bigramCount
            while (low < high) {
                val middle = (low + high) ushr 1
                if (buffer.getInt(bigramOffset + middle * BIGRAM_ENTRY) < wordId) {
                    low = middle + 1
                } else {
                    high = middle
                }
            }
            return low
        }

        /** Первый индекс триграммы, начинающейся не раньше двух заданных слов. */
        private fun trigramLowerBound(firstId: Int, secondId: Int): Int {
            val buffer = mapped ?: return 0
            var low = 0
            var high = trigramCount
            while (low < high) {
                val middle = (low + high) ushr 1
                val base = trigramOffset + middle * TRIGRAM_ENTRY
                val first = buffer.getInt(base)
                val before = first < firstId ||
                    (first == firstId && buffer.getInt(base + 4) < secondId)
                if (before) low = middle + 1 else high = middle
            }
            return low
        }

        /** Первый индекс квадрирграммы, начинающейся не раньше трёх заданных слов. */
        private fun quadgramLowerBound(firstId: Int, secondId: Int, thirdId: Int): Int {
            val buffer = mapped ?: return 0
            var low = 0
            var high = quadgramCount
            while (low < high) {
                val middle = (low + high) ushr 1
                val base = quadgramOffset + middle * QUADGRAM_ENTRY
                val first = buffer.getInt(base)
                val second = buffer.getInt(base + 4)
                val before = first < firstId ||
                    (first == firstId && second < secondId) ||
                    (first == firstId && second == secondId &&
                        buffer.getInt(base + 8) < thirdId)
                if (before) low = middle + 1 else high = middle
            }
            return low
        }

        private fun readHeader(buffer: MappedByteBuffer) {
            if (buffer.getInt(0) != MAGIC) {
                throw IllegalStateException("n-граммы: неверная подпись")
            }
            val version = buffer.getInt(4)
            if (version != FORMAT_VERSION) {
                throw IllegalStateException("n-граммы: неподдерживаемая версия $version")
            }
            dictionaryWords = buffer.getInt(12)
            bigramCount = buffer.getInt(16)
            trigramCount = buffer.getInt(20)
            quadgramCount = buffer.getInt(24)
            bigramOffset = buffer.getInt(28)
            trigramOffset = buffer.getInt(32)
            quadgramOffset = buffer.getInt(36)
            if (bigramCount < 0 || trigramCount < 0 || quadgramCount < 0) {
                throw IllegalStateException("n-граммы: пустые счётчики")
            }
            if (bigramOffset + bigramCount.toLong() * BIGRAM_ENTRY > buffer.limit() ||
                trigramOffset + trigramCount.toLong() * TRIGRAM_ENTRY > buffer.limit() ||
                quadgramOffset + quadgramCount.toLong() * QUADGRAM_ENTRY > buffer.limit()
            ) {
                throw IllegalStateException("n-граммы: данные выходят за файл")
            }
        }

        /**
         * Имя распакованного файла задаёт AssetPack: версия, размер и
         * контрольная сумма исходника.
         */
    }

    /**
     * Бор слов: отсортированный словарь складывается в префиксное дерево.
     *
     * По бору идёт лучевой поиск шумового канала: он перебирает не слова
     * целиком, а префиксы, и держит лучшие варианты на каждом шаге.
     *
     * В бор идёт частотная верхушка словаря: полный словарь в дерево не
     * помещается, а для исправления хватает частых слов. Дети узла лежат
     * подряд — обход не требует списков и указателей.
     */
    private class LexiconTrie {

        /** Готово ли дерево. */
        var ready = false

        /** Буква на ребре к узлу. */
        var nodeLetter = CharArray(0)

        /** Индекс слова словаря в узле, -1 если слова тут нет. */
        var nodeWord = IntArray(0)

        /** Начало детей узла в массивах детей. */
        var nodeChildStart = IntArray(0)

        /** Сколько детей у узла. */
        var nodeChildCount = IntArray(0)

        /** Буквы детей. */
        var childLetter = CharArray(0)

        /** Узлы детей. */
        var childNode = IntArray(0)

        /** Сколько слов в дереве. */
        var wordCount = 0

        /**
         * Построить дерево по частотной верхушке словаря.
         *
         * Слова идут по алфавиту, поэтому дети узла добавляются в порядке
         * букв, а дерево строится без сортировок и без поиска по детям.
         */
        fun build(dictionary: WordDictionary, limit: Int) {
            if (!dictionary.isReady || limit <= 0) return
            val indices = dictionary.topIndices(limit)
            if (indices.isEmpty()) return
            val texts = dictionary.textsAt(indices)
            if (texts.isEmpty()) return
            val builder = Builder()
            for (text in texts) {
                builder.add(text.word, text.index)
            }
            builder.finish(this)
            wordCount = texts.size
            ready = true
        }

        /**
         * Дерево в процессе построения: дети узла лежат списком.
         */
        private class Builder {
            private var letter = CharArray(256)
            private var wordIndex = IntArray(256) { -1 }
            private var firstChild = IntArray(256) { -1 }
            private var nextSibling = IntArray(256) { -1 }
            private var size = 1

            fun add(word: String, index: Int) {
                var node = 0
                for (char in word) {
                    var child = firstChild[node]
                    while (child >= 0 && letter[child] != char) {
                        child = nextSibling[child]
                    }
                    if (child < 0) {
                        child = newNode(char)
                        nextSibling[child] = firstChild[node]
                        firstChild[node] = child
                    }
                    node = child
                }
                wordIndex[node] = index
            }

            private fun newNode(char: Char): Int {
                ensure(size + 1)
                letter[size] = char
                wordIndex[size] = -1
                firstChild[size] = -1
                nextSibling[size] = -1
                return size++
            }

            private fun ensure(capacity: Int) {
                if (capacity <= letter.size) return
                var newSize = letter.size * 2
                while (newSize < capacity) newSize *= 2
                letter = letter.copyOf(newSize)
                wordIndex = wordIndex.copyOf(newSize)
                firstChild = firstChild.copyOf(newSize)
                nextSibling = nextSibling.copyOf(newSize)
            }

            /** Раскладывает дерево: дети узла идут подряд. */
            fun finish(trie: LexiconTrie) {
                val total = size
                trie.nodeLetter = letter.copyOf(total)
                trie.nodeWord = wordIndex.copyOf(total)
                trie.nodeChildStart = IntArray(total)
                trie.nodeChildCount = IntArray(total)
                var children = 0
                for (node in 0 until total) {
                    var count = 0
                    var child = firstChild[node]
                    while (child >= 0) {
                        count++
                        child = nextSibling[child]
                    }
                    trie.nodeChildCount[node] = count
                    trie.nodeChildStart[node] = children
                    children += count
                }
                trie.childLetter = CharArray(children)
                trie.childNode = IntArray(children)
                for (node in 0 until total) {
                    var position = trie.nodeChildStart[node]
                    var child = firstChild[node]
                    while (child >= 0) {
                        trie.childLetter[position] = letter[child]
                        trie.childNode[position] = child
                        position++
                        child = nextSibling[child]
                    }
                }
            }
        }
    }

    /**
     * Исправление по попаданиям: слово и насколько оно лучше набранного.
     *
     * Язык и тип контекста запоминаются вместе со словом: исправление из
     * одного языка или из другого типа поля к текущему вводу отношения не
     * имеют.
     */
    internal class TouchCorrection(
        val typed: String,
        val word: String,
        val gain: Double,
        val frequency: Double,
        val language: Language,
        val type: InputContextType
    )

    /**
     * Состояние свайп-ввода: найденные слова и то, что сейчас в поле.
     *
     * Кандидаты находит фон по форме жеста, а порядок им задаёт конвейер
     * подсказок: языковая модель решает, какое слово поставить в поле.
     * Пока в поле стоит слово свайпа, его варианты остаются в строке
     * подсказок, где их можно выбрать ещё раз.
     */
    internal class SwipeState(
        val id: Int,
        val language: Language,
        val candidates: List<SwipeCandidate>,
        /** Слово, которое сейчас в поле. */
        var committed: String = "",
        /** Какой вариант стоит в поле. */
        var variantIndex: Int = 0
    )

    /**
     * Конвейер подсказок: сбор кандидатов, оценка, слоты и автопоправка.
     *
     * Расчёт идёт в его собственном фоновом потоке: ввод букв не ждёт.
     */
    internal val pipeline = SuggestionPipeline(this)

    /**
     * Подготовка данных (словарь, n-граммы, модели) идёт в отдельном потоке:
     * она долгая и не должна задерживать расчёт подсказок.
     */
    private val loadingExecutor = Executors.newSingleThreadExecutor()

    /** Счётчик отмены поиска: новая буква отменяет текущий поиск. */
    internal val touchGeneration = AtomicInteger(0)

    /** Боры слов: по одному на язык. */
    private val trieRu = LexiconTrie()
    private val trieEn = LexiconTrie()

    /** Найденное исправление по попаданиям: используется при автопоправке. */
    @Volatile
    internal var cachedTouchCorrection: TouchCorrection? = null

    /** Состояние свайп-ввода: кандидаты и слово в поле. */
    @Volatile
    internal var swipeState: SwipeState? = null

    /** Счётчик свайпов: по нему видно, что результат конвейера устарел. */
    private val swipeGeneration = AtomicInteger(0)

    /** Подсказки, показанные сейчас в строке подсказок. */
    private var displayedSuggestions: List<Suggestion> = emptyList()

    /** Текст перед курсором на момент последнего запроса подсказок. */
    @Volatile
    internal var latestBefore = ""

    @Volatile
    private var dictionaryLoaded = false
    private val dictionaryLoadRequested = AtomicBoolean(false)

    private val dictionaryRu = WordDictionary()
    private val dictionaryEn = WordDictionary()

    /** N-граммы корпуса: топ-биграммы и триграммы со Stupid Backoff. */
    private val ngramRu = NgramStore()
    private val ngramEn = NgramStore()

    /**
     * Нейросети-переранжировщики кандидатов n-грамм. Файлы моделей в assets
     * не обязательны: без них подсказки остаются чисто n-граммными.
     */
    private val neuralRu = NeuralReranker("neural_ru.tflite", "neural_ru.map")
    private val neuralEn = NeuralReranker("neural_en.tflite", "neural_en.map")

    /**
     * Пользовательские модели: по одной на язык.
     *
     * Это то, чему клавиатура научилась на фразах: словарь пользователя и
     * n-граммы до четвёртого порядка. Модели лежат в приватных файлах
     * приложения, по файлу на язык, а в памяти держатся таблицы n-грамм.
     */
    private val userModelRu = UserModel(service, Language.RU)
    private val userModelEn = UserModel(service, Language.EN)

    /** Обучение идёт в фоне: ввод букв не ждёт расчёта модели. */
    private val learningExecutor = Executors.newSingleThreadExecutor()

    /** Слова текущей фразы, которые модель уже учла. */
    private val trainedWords = mutableListOf<String>()

    /** Язык последней посчитанной фразы. */
    private var trainedLanguage: Language? = null

    /** Тип контекста последней посчитанной фразы. */
    private var trainedType: InputContextType? = null

    // --- Буферы лучевого поиска по бору ---------------------------------------
    // Состояния луча и их преемники: массивы переиспользуются, поиск идёт
    // в фоне, но лишних объектов в нём тоже не хочется.

    private val beamNode = IntArray(TOUCH_BEAM_WIDTH)
    private val beamObs = IntArray(TOUCH_BEAM_WIDTH)
    private val beamCost = DoubleArray(TOUCH_BEAM_WIDTH)
    private val beamPrevLetter = CharArray(TOUCH_BEAM_WIDTH)
    private val beamPrevObs = IntArray(TOUCH_BEAM_WIDTH)
    private val beamExtra = IntArray(TOUCH_BEAM_WIDTH)
    private val beamSkipped = IntArray(TOUCH_BEAM_WIDTH)

    private val nextNode = IntArray(TOUCH_BEAM_CAPACITY)
    private val nextObs = IntArray(TOUCH_BEAM_CAPACITY)
    private val nextCost = DoubleArray(TOUCH_BEAM_CAPACITY)
    private val nextPrevLetter = CharArray(TOUCH_BEAM_CAPACITY)
    private val nextPrevObs = IntArray(TOUCH_BEAM_CAPACITY)
    private val nextExtra = IntArray(TOUCH_BEAM_CAPACITY)
    private val nextSkipped = IntArray(TOUCH_BEAM_CAPACITY)
    private val stateOrder = IntArray(TOUCH_BEAM_CAPACITY)

    fun invalidate() {
        pipeline.invalidate()
    }

    /**
     * Подсказка, показанная на кнопке: по ней строка подсказок выбирает действие.
     *
     * Кнопка показывает подпись (у набранного слова она в кавычках), поэтому
     * ищем и по подписи, и по самому слову.
     */
    internal fun findSuggestion(label: String): Suggestion? =
        displayedSuggestions.firstOrNull { it.label == label } ?:
            displayedSuggestions.firstOrNull { it.word == label }

    /**
     * Результат конвейера показывается в строке подсказок.
     *
     * Слоты уже разложены: слева, в центре и справа.
     */
    internal fun applyPipelineResult(result: PipelineResult) {
        val suggestions = result.slots.map { slot ->
            Suggestion(
                word = slot.word,
                action = slot.action,
                original = slot.original,
                label = slot.label,
                highlighted = slot.highlighted,
                score = slot.score,
                spanLength = slot.spanLength
            )
        }
        setSuggestions(suggestions)
        if (result.swipeId > 0) applySwipeResult(result)
    }

    fun shutdown() {
        try {
            learningExecutor.execute {
                userModelRu.save()
                userModelEn.save()
            }
            learningExecutor.shutdown()
        } catch (_: Throwable) {
        }
        try {
            pipeline.shutdown()
        } catch (_: Throwable) {
        }
        try {
            loadingExecutor.shutdownNow()
        } catch (_: Throwable) {
        }
        dictionaryRu.close()
        dictionaryEn.close()
        ngramRu.close()
        ngramEn.close()
        neuralRu.close()
        neuralEn.close()
    }

    /**
     * Пересчёт подсказок. Вызывается с главного потока.
     *
     * Расчёт уходит в фон конвейера и не чаще раза в 50 мс: пока считается
     * текущий запрос, следующий только запоминается и выполняется сразу
     * после.
     */
    fun updateSuggestions() {
        pipeline.requestUpdate()
    }

    fun requestDictionaryLoad() {
        if (dictionaryLoaded || service.destroyed) return
        if (!dictionaryLoadRequested.compareAndSet(false, true)) return
        try {
            loadingExecutor.execute {
                try {
                    loadDictionaryBlocking()
                } finally {
                    dictionaryLoadRequested.set(false)
                }
            }
            // Модели пользователя читаются в фоне: к первому расчёту подсказок
            // они уже готовы.
            learningExecutor.execute {
                try {
                    userModelRu.ensureLoaded()
                    userModelEn.ensureLoaded()
                } catch (t: Throwable) {
                    Diag.e("KB", "не удалось прочитать модель пользователя", t)
                }
            }
        } catch (t: Throwable) {
            dictionaryLoadRequested.set(false)
            Diag.e("KB", "dictionary preload failed", t)
        }
    }

    fun ensureDictionaryLoaded() {
        if (dictionaryLoaded) return
        if (Looper.myLooper() == Looper.getMainLooper()) {
            // С главного потока не ждём: подсказки появятся, когда словарь готов.
            requestDictionaryLoad()
            return
        }
        loadDictionaryBlocking()
    }

    /**
     * Конец слова: пользователь нажал пробел.
     *
     * Учится фраза, а не буква: модель получает слова текущего предложения и
     * считает по ним униграммы, биграммы, триграммы и квадриграммы. Слова,
     * которые модель уже видела в этой фразе, повторно не считаются.
     */
    fun learnWordCompleted() {
        trainBoundary(afterBoundary = true)
    }

    /**
     * Конец предложения: точка или Enter.
     *
     * Учится предложение, которое только что закончилось.
     */
    fun learnSentenceCompleted() {
        trainBoundary(afterBoundary = false)
    }

    /** Сбрасывает состояние фразы: следующее предложение считается заново. */
    fun resetTraining() {
        trainedWords.clear()
        trainedLanguage = null
        trainedType = null
    }

    /**
     * Обучение на границе предложения.
     *
     * @param afterBoundary true — граница прошла (пробел) и предложение
     *   продолжается: учтённые слова запоминаются; false — предложение
     *   закончилось (точка, Enter) и следующее считается заново.
     */
    private fun trainBoundary(afterBoundary: Boolean) {
        if (!learningAllowed()) return
        val ic = service.currentInputConnection ?: return
        val before = service.getTextBeforeCursor(ic, 400)
        if (before.isEmpty()) return
        val language = service.language
        val type = service.currentInputContext.type
        // Слова текущего предложения: точка и Enter ещё не попали в поле,
        // поэтому предложение ещё целое.
        val words = sentenceWords(before, language)
        if (words.isEmpty()) {
            if (!afterBoundary) resetTraining()
            return
        }
        val fromIndex = newWordsIndex(words, language, type)
        // Предложение закрыто: следующее считается заново.
        trainedWords.clear()
        trainedLanguage = language
        trainedType = type
        if (afterBoundary) trainedWords.addAll(words)
        if (fromIndex >= words.size) return
        val model = userModelFor(language)
        val phrase = words.toList()
        learningExecutor.execute {
            try {
                model.train(phrase, fromIndex, type) { word -> isBaseWord(word, language) }
            } catch (t: Throwable) {
                Diag.e("KB", "обучение модели не удалось", t)
            }
        }
    }

    /**
     * Можно ли учиться: не пароль, не номер карты, подсказки включены,
     * приватный режим выключен.
     */
    private fun learningAllowed(): Boolean {
        if (service.learningBlocked()) return false
        if (!service.suggestionsEnabled) return false
        if (service.incognitoMode) return false
        if (isNumericInput()) return false
        // В адресах и почтовых адресах слов нет: учиться там нечему.
        if (!service.currentInputContext.learns) return false
        return true
    }

    /**
     * Поле с числом: номер карты, телефон, PIN-код. По таким полам модель не
     * учится вовсе.
     */
    private fun isNumericInput(): Boolean {
        val info = service.currentInputEditorInfo ?: return false
        val inputClass = info.inputType and InputType.TYPE_MASK_CLASS
        return inputClass == InputType.TYPE_CLASS_NUMBER ||
            inputClass == InputType.TYPE_CLASS_PHONE
    }

    /**
     * Индекс первого слова фразы, которого модель ещё не видела.
     *
     * Если фраза совпадает с уже посчитанной — берём только новые слова.
     * Если фразу изменили, сменили приложение или тип поля — считаем её
     * целиком.
     */
    private fun newWordsIndex(
        words: List<String>,
        language: Language,
        type: InputContextType
    ): Int {
        if (trainedLanguage != language) return 0
        if (trainedType != type) return 0
        val previous = trainedWords
        if (previous.size > words.size) return 0
        for (index in previous.indices) {
            if (previous[index] != words[index]) return 0
        }
        return previous.size
    }

    /** Слово есть в базовом словаре. */
    private fun isBaseWord(word: String, language: Language): Boolean {
        val dictionary = dictionaryFor(language)
        if (!dictionary.isReady) return false
        return dictionary.exactIndex(word) >= 0
    }

    fun matchesLanguage(word: String, language: Language): Boolean {
        if (word.isEmpty()) return false
        return word.all { char ->
            if (language == Language.RU) {
                char in 'а'..'я' || char == 'ё'
            } else {
                char in 'a'..'z'
            }
        }
    }

    fun currentTokenLength(text: String): Int {
        if (text.isEmpty() || text.last().isWhitespace()) return 0
        val lastWhitespace = text.indexOfLast { it.isWhitespace() }
        return text.length - (lastWhitespace + 1)
    }

    internal fun currentWordPrefix(text: String): String {
        if (text.isEmpty() || text.last().isWhitespace()) return ""
        val token = text.split(Regex("\\s+")).lastOrNull() ?: return ""
        if (token.lastOrNull()?.isLetter() != true) return ""
        return token.filter { it.isLetter() }.lowercase()
    }

    fun extractWords(text: String): List<String> =
        text.split(Regex("\\s+"))
            .map { token -> token.filter { it.isLetter() }.lowercase() }
            .filter { it.isNotEmpty() }

    /**
     * Есть ли такое слово в словаре или в словаре пользователя.
     *
     * Пользовательский словарь берётся из среза текущего контекста: слово,
     * выученное в чатах, считается своим и в заметках.
     */
    fun isKnownWord(word: String, language: Language): Boolean {
        val dictionary = dictionaryFor(language)
        if (dictionary.isReady && dictionary.exactIndex(word) != -1) return true
        return userModelFor(language).wordWeight(word, currentType()) > 0.0
    }

    /**
     * Решение об автопоправке для набранного слова.
     *
     * Решение принимает конвейер подсказок: тем же расчётом, что и строка
     * подсказок, но со строгим порогом. Пробел заменяет слово только при
     * высокой уверенности.
     */
    fun autocorrectDecision(word: String, language: Language): AutocorrectDecision? =
        pipeline.autocorrectDecision(word, language, currentType())

    /**
     * Самое частое слово, отличающееся от введённого не больше чем на две
     * буквы. Возвращает null, если исправлять нечего.
     */
    fun autocorrectCandidate(word: String, language: Language): String? =
        autocorrectDecision(word, language)?.word

    /**
     * Кандидаты-исправления для набранного слова.
     *
     * Поиск идёт по префиксам и длине: сначала слова на расстоянии 1 точным
     * поиском, затем слова на расстоянии 2 по диапазонам префиксов словаря.
     * Все слова словаря при этом не перебираются.
     *
     * Поиск ограничен бюджетом времени: он идёт после каждой буквы, и
     * долгий поиск исправлений задерживает подсказки.
     *
     * Слова пользователя берутся из среза текущего контекста: опечатку в чате
     * исправляет то, что пользователь писал в чатах.
     *
     * Настоящее слово словаря исправляется только если оно редкое, а
     * исправление намного чаще: опечатки вроде «првиет» в словаре есть, но
     * встречаются копейки раз. Свои слова пользователя не исправляются
     * никогда.
     */
    internal fun findCorrections(
        typed: String,
        language: Language,
        type: InputContextType
    ): List<Correction> {
        if (typed.length < TYPO_MIN_LENGTH) return emptyList()
        val dictionary = dictionaryFor(language)
        if (!dictionary.isReady) return emptyList()
        // Слово пользователя не исправляем.
        if (isUserWord(typed, language, type)) return emptyList()

        ensureUserModelReady()
        val allowProfanity = service.profanitySuggestionsEnabled
        val corrections = LinkedHashMap<String, Correction>()
        val deadline = System.nanoTime() + CORRECTION_BUDGET_MS * 1_000_000L

        // Словарь: слова на расстоянии 1 и 2 от набранного.
        val found = dictionaryCorrections(
            dictionary,
            typed,
            alphabetFor(language),
            MAX_CORRECTION_DISTANCE,
            deadline,
            CORRECTION_SEED_LIMIT,
            CORRECTION_SCAN_LIMIT
        )
        for (candidate in found) {
            offerCorrection(
                corrections, candidate.word, candidate.distance, candidate.completion,
                typed, language, dictionary, allowProfanity, type
            )
        }

        // Слова пользователя: они могут быть и не в словаре. Смотрятся только
        // самые частые из них, чтобы проверка не тормозила ввод.
        val workspace = DistanceWorkspace(typed.length + 1)
        for ((word, _) in learnedWords(language, type).take(CORRECTION_USER_SCAN_LIMIT)) {
            if (abs(word.length - typed.length) > MAX_CORRECTION_DISTANCE) continue
            val distance = damerauLevenshteinAtMost(
                typed, word, MAX_CORRECTION_DISTANCE, workspace
            )
            if (distance in 1..MAX_CORRECTION_DISTANCE) {
                offerCorrection(
                    corrections, word, distance, false, typed, language, dictionary,
                    allowProfanity, type
                )
            }
        }

        // Настоящее слово словаря: оставляем только настоящие опечатки.
        // Частота набранного слова известна: у опечатки она копеечная, а у
        // правильного слова — на порядки выше. Слово пользователя сюда не
        // попадает: его не трогаем вообще.
        val typedFrequency = frequencyOf(typed, language)
        if (typedFrequency > 0.0) {
            val limit = if (typedFrequency < RARE_WORD_FREQUENCY) {
                typedFrequency * CORRECTION_FREQUENCY_RATIO
            } else {
                Double.MAX_VALUE
            }
            val iterator = corrections.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                if (entry.value.frequency < limit) iterator.remove()
            }
        }

        return corrections.values
            .sortedWith(
                compareByDescending<Correction> { it.rating }
                    .thenBy { it.distance }
                    .thenBy { it.word }
            )
            .take(CANDIDATE_LIMIT)
    }

    /** Добавляет кандидата, если слово действительно словарное или выученное. */
    private fun offerCorrection(
        out: MutableMap<String, Correction>,
        word: String,
        distance: Int,
        completion: Boolean,
        typed: String,
        language: Language,
        dictionary: WordDictionary,
        allowProfanity: Boolean,
        type: InputContextType
    ) {
        if (word.isEmpty() || word == typed) return
        if (!completion && abs(word.length - typed.length) > MAX_CORRECTION_DISTANCE) return
        if (!matchesLanguage(word, language)) return
        if (!allowProfanity && dictionary.isProfaneWord(word)) return
        val frequency = frequencyOf(word, language)
        val learn = learnedWeight(word, language, type)
        if (frequency <= 0.0 && learn <= 0.0) return
        val existing = out[word]
        if (existing != null && existing.distance <= distance) return
        out[word] = Correction(
            word = word,
            distance = distance,
            frequency = frequency,
            learnWeight = learn,
            neighborMatches = neighborKeyMatches(typed, word, language)
        )
    }

    /** Соседние ли клавиши: «ы»/«в», «о»/«л» и другие пары раскладки. */
    private fun neighborKeyMatches(typed: String, word: String, language: Language): Int {
        if (typed.length != word.length) return 0
        val neighbors = if (language == Language.RU) RU_KEY_NEIGHBORS else EN_KEY_NEIGHBORS
        var matches = 0
        for (index in typed.indices) {
            if (typed[index] != word[index] &&
                neighbors[typed[index]]?.contains(word[index]) == true
            ) {
                matches++
            }
        }
        return matches
    }

    private fun alphabetFor(language: Language): String =
        if (language == Language.RU) RU_ALPHABET else EN_ALPHABET

    /** Своё слово: пользователь уже вводил его несколько раз. */
    internal fun isUserWord(
        word: String,
        language: Language,
        type: InputContextType
    ): Boolean = userModelFor(language).isUserWord(word, type)

    /**
     * Слова предложения после последнего его конца: точка, «!», «?» или
     * Enter сбрасывают контекст — слова предыдущего предложения не
     * продолжают предсказание и не участвуют в обучении n-грамм.
     */
    private fun sentenceWords(text: String, language: Language): List<String> {
        var start = 0
        for (index in text.indices) {
            if (text[index] in SENTENCE_END) {
                start = index + 1
            }
        }
        return extractWords(text.substring(start)).filter { matchesLanguage(it, language) }
    }

    /**
     * Слова контекста предсказания: слова текущего предложения без слова,
     * которое сейчас набирается.
     */
    internal fun contextWords(before: String, language: Language): List<String> {
        val tokenLength =
            if (currentWordPrefix(before).isEmpty()) 0 else currentTokenLength(before)
        val text = if (tokenLength > 0) before.dropLast(tokenLength) else before
        return sentenceWords(text, language)
    }

    /**
     * Лучший вариант с «ё» для набранного слова.
     *
     * Если слово без «ё» вообще отсутствует в словаре, вариант с «ё» —
     * очевидное восстановление. Если оба написания есть в словаре, решает
     * контекст: вариант должен встречаться в n-граммах заметно чаще
     * набранного. Без такого перевеса слово не трогаем — «все» и «всё»
     * слишком разные, чтобы угадывать.
     */
    internal fun restoreYo(
        typed: String,
        language: Language,
        type: InputContextType,
        pool: NgramPool
    ): YoRestoration? {
        if (language != Language.RU) return null
        if (typed.length < TYPO_MIN_LENGTH || 'ё' in typed || 'е' !in typed) return null
        val dictionary = dictionaryFor(language)
        if (!dictionary.isReady) return null
        if (isUserWord(typed, language, type)) return null
        return restoreYoWord(typed, dictionary, pool)
    }

    /**
     * Перевод набранного слова по таблице раскладок.
     *
     * Слова нет в словаре текущей раскладки, но по таблице QWERTY↔ЙЦУКЕН оно
     * становится словом словаря другой: «ghbdtn» в английской раскладке — это
     * «привет» в русской.
     *
     * null — перевода нет: слово есть в словаре текущей раскладки, оно своё
     * слово пользователя, в словаре другой раскладки такого слова нет или
     * словарь ещё не готов.
     */
    internal fun layoutTranslation(
        typed: String,
        language: Language,
        type: InputContextType
    ): LayoutTranslation.Hint? {
        if (typed.length < LayoutTranslation.MIN_LENGTH) return null
        val current = dictionaryFor(language)
        if (!current.isReady) return null
        // Слово есть в словаре текущей раскладки: переводить нечего.
        if (current.exactIndex(typed) >= 0) return null
        // Свои слова пользователя не трогаем никогда.
        if (isUserWord(typed, language, type)) return null
        val translated = LayoutTranslation.translate(typed)?.lowercase() ?: return null
        val target = if (language == Language.RU) Language.EN else Language.RU
        val dictionary = dictionaryFor(target)
        if (!dictionary.isReady) return null
        val index = dictionary.exactIndex(translated)
        if (index < 0) return null
        // Нецензурное слово не показываем, если такие подсказки выключены.
        if (!service.profanitySuggestionsEnabled && dictionary.isProfane(index)) return null
        return LayoutTranslation.Hint(
            word = translated,
            original = typed,
            frequency = dictionary.frequencyAt(index).toDouble()
        )
    }

    /**
     * Показ результата конвейера в строке подсказок.
     *
     * Слоты приходят уже разложенными: слева, в центре и справа. Центр
     * выделен цветом темы, а поправка в центре — ещё и подчёркиванием.
     *
     * Скопированное и скриншот стоят своей полосой под строкой подсказок
     * и слоты не занимают.
     */
    internal fun setSuggestions(suggestions: List<Suggestion>) {
        displayedSuggestions = suggestions
        for (start in service.suggestionButtons.indices step 3) {
            for (offset in 0 until 3) {
                val index = start + offset
                if (index >= service.suggestionButtons.size) break
                val button = service.suggestionButtons[index]
                val suggestion = suggestions.getOrNull(offset)
                val label = suggestion?.label.orEmpty()
                button.text = label
                button.isEnabled = label.isNotEmpty()
                button.alpha = if (label.isEmpty()) 0.35f else 1f
                val center = offset == 1
                button.setTextColor(service.styler.suggestionTextColor(center))
                button.paintFlags = if (suggestion?.highlighted == true) {
                    button.paintFlags or Paint.UNDERLINE_TEXT_FLAG
                } else {
                    button.paintFlags and Paint.UNDERLINE_TEXT_FLAG.inv()
                }
                button.background = service.suggestionBackgrounds.getOrNull(index)?.let {
                    if (center) it.second else it.first
                } ?: service.styler.makeSuggestionBackground(center)
            }
        }
    }

    /**
     * Слово, которое пользователь сейчас набирает: только буквы текущего слова.
     */
    internal fun currentTypedWord(text: String): String {
        if (text.isEmpty() || text.last().isWhitespace()) return ""
        val start = text.indexOfLast { it.isWhitespace() } + 1
        val token = text.substring(start)
        if (token.isEmpty() || !token.all { it.isLetter() }) return ""
        return token.lowercase()
    }

    /** Набранный кусок без пробелов: в адресе это может быть «user@gma». */
    internal fun currentRawToken(text: String): String {
        if (text.isEmpty() || text.last().isWhitespace()) return ""
        val start = text.indexOfLast { it.isWhitespace() } + 1
        return text.substring(start)
    }

    /** Тип контекста текущего поля. */
    internal fun currentType(): InputContextType = service.currentInputContext.type

    internal fun frequencyOf(word: String, language: Language): Double {
        val dictionary = dictionaryFor(language)
        if (!dictionary.isReady) return 0.0
        val index = dictionary.exactIndex(word)
        if (index < 0) return 0.0
        return dictionary.frequencyAt(index).toDouble()
    }

    internal fun dictionaryFor(language: Language): WordDictionary =
        if (language == Language.RU) dictionaryRu else dictionaryEn

    private fun ngramStoreFor(language: Language): NgramStore =
        if (language == Language.RU) ngramRu else ngramEn

    internal fun neuralFor(language: Language): NeuralReranker =
        if (language == Language.RU) neuralRu else neuralEn

    private fun loadDictionaryBlocking() {
        if (dictionaryLoaded) return
        synchronized(this) {
            if (dictionaryLoaded) return
            // По требованию: сначала язык, на котором печатают сейчас, — без
            // него подсказок нет. Второй язык грузится следом, тоже в фоне.
            val current = service.language
            val other = if (current == Language.RU) Language.EN else Language.RU
            loadLanguage(current)
            loadLanguage(other)
            dictionaryLoaded = dictionaryRu.isReady || dictionaryEn.isReady
            // Старое обучение из настроек больше не нужно: учит модель.
            migrateLegacyLearning()
        }
        // Боры слов для шумового канала строятся отдельно: подсказки от
        // этого не ждут.
        buildTriesAsync()
        service.uiHandler.post {
            if (!service.destroyed) updateSuggestions()
        }
    }

    /**
     * Готовит данные одного языка: словарь, n-граммы и нейросеть.
     *
     * Файлы лежат в приложении сжатыми и распаковываются здесь, в фоне:
     * ввод букв их не ждёт.
     */
    private fun loadLanguage(language: Language) {
        val dictionary = dictionaryFor(language)
        val ngrams = ngramStoreFor(language)
        val neural = neuralFor(language)
        if (!dictionary.isReady) {
            dictionary.open(service, dictionaryAsset(language))
        }
        // N-граммы ссылаются на индексы слов словаря: открываются после
        // словаря и сверяются с ним. Файла может не быть — тогда
        // предсказание работает по словарю и обучению.
        if (!ngrams.isReady && dictionary.isReady) {
            ngrams.open(service, ngramAsset(language), dictionary)
        }
        // Нейросеть переранжирует кандидатов n-грамм: ей нужны словарь и
        // сама необязательна — без файла модели подсказки остаются
        // n-граммными.
        if (!neural.isReady && dictionary.isReady) {
            neural.open(service, dictionary)
        }
    }

    /** Имя файла словаря языка. */
    private fun dictionaryAsset(language: Language): String =
        if (language == Language.RU) WordDictionary.ASSET_RU else WordDictionary.ASSET_EN

    /** Имя файла n-грамм языка. */
    private fun ngramAsset(language: Language): String =
        if (language == Language.RU) NgramStore.ASSET_RU else NgramStore.ASSET_EN

    /**
     * Построить боры слов в фоне: частотная верхушка словаря.
     *
     * Дерево нужно поиску по шумовому каналу, а он идёт после каждой буквы,
     * поэтому строится один раз и в отдельном потоке.
     */
    private fun buildTriesAsync() {
        try {
            loadingExecutor.execute {
                try {
                    buildTouchTries()
                    buildSwipeLexicons()
                    Diag.i(
                        "KB",
                        "боры слов готовы",
                        "ru" to trieRu.wordCount,
                        "en" to trieEn.wordCount
                    )
                } catch (t: Throwable) {
                    Diag.e("KB", "не удалось построить бор слов", t)
                }
            }
        } catch (t: Throwable) {
            Diag.e("KB", "бор слов не построен", t)
        }
    }

    /**
     * Лексиконы свайп-ввода: частотная верхушка словаря по каждому языку.
     *
     * Собираются вместе с бором слов: ввод букв их не ждёт, а свайп без
     * лексикона работать не может.
     */
    private fun buildSwipeLexicons() {
        service.swipeEngine.buildLexicon(dictionaryRu, Language.RU)
        service.swipeEngine.buildLexicon(dictionaryEn, Language.EN)
    }

    /**
     * Построить боры слов по частотной верхушке словаря.
     *
     * Отдельно от [buildTriesAsync], чтобы проверка на JVM могла собрать бор
     * из настоящего файла словаря.
     */
    internal fun buildTouchTries() {
        trieRu.build(dictionaryRu, TOUCH_TRIE_WORDS)
        trieEn.build(dictionaryEn, TOUCH_TRIE_WORDS)
    }

    // --- Свайп-ввод ------------------------------------------------------------

    /**
     * Свайп закончился: кандидаты ищутся в фоне, порядок им задаёт конвейер.
     *
     * Распознавание не ждёт конвейер и наоборот: у свайпа свой фоновый
     * поток, а найденные слова приходят в конвейер как обычные кандидаты.
     */
    fun submitSwipe(gesture: SwipeGesture) {
        if (service.suggestionsBlocked()) return
        val language = service.language
        val token = swipeGeneration.incrementAndGet()
        service.swipeEngine.recognizeAsync(gesture, language) { candidates ->
            // Пока считали, пользователь мог напечатать что-то ещё: жест
            // больше не нужен, и слово вставать в поле не должно.
            if (token != swipeGeneration.get()) return@recognizeAsync
            if (candidates.isEmpty()) {
                Diag.d("SUG", "свайп: подходящих слов нет")
                // Слова не нашлось. Пройденные буквы вводим только у явно
                // осознанного длинного свайпа. У короткого жеста это была
                // бы случайная прокатка пальца при печати, поэтому вводим
                // букву, с которой началось нажатие, — как обычный тап.
                if (gesture.deliberate && gesture.letters.size >= 3) {
                    service.inputActions.commitSwipeWord(String(gesture.letters))
                } else {
                    service.inputActions.commitSwipeWord(gesture.firstLetter.toString())
                }
                return@recognizeAsync
            }
            val state = SwipeState(token, language, candidates)
            swipeState = state
            pipeline.requestSwipe(state)
        }
    }

    /**
     * Кандидаты свайпа для запроса конвейера.
     *
     * Пока в поле стоит слово свайпа, его варианты остаются в строке
     * подсказок: пользователь может выбрать другое. Как только пользователь
     * дописал слово сам, варианты больше не годятся.
     */
    internal fun swipeCandidatesForRequest(before: String): SwipeState? {
        val state = swipeState ?: return null
        if (state.language != service.language) return null
        if (state.candidates.isEmpty()) return null
        if (state.committed.isEmpty()) return null
        val token = currentTypedWord(before)
        if (!token.equals(state.committed, ignoreCase = true)) {
            swipeState = null
            return null
        }
        return state
    }

    /**
     * Результат конвейера по свайпу: лучшее слово встаёт в поле.
     *
     * Конвейер отсортировал кандидаты языковой моделью, поэтому в поле идёт
     * не самое похожее на жест слово, а то, которое подходит по контексту.
     */
    private fun applySwipeResult(result: PipelineResult) {
        val state = swipeState ?: return
        if (state.id != result.swipeId) return
        if (state.committed.isNotEmpty()) return
        val best = result.slots.getOrNull(1)?.word.orEmpty()
        if (best.isEmpty()) return
        service.inputActions.commitSwipeWord(best)
    }

    /**
     * Слово свайпа в поле: варианты остаются в строке подсказок, а
     * автопоправка это слово не трогает.
     */
    fun noteSwipeWord(word: String) {
        val state = swipeState ?: return
        val lower = word.lowercase()
        val index = state.candidates.indexOfFirst { it.word == lower }
        if (index < 0) {
            clearSwipe()
            return
        }
        state.committed = lower
        state.variantIndex = index
    }

    /** Слово в поле — это слово свайпа: автопоправка его не трогает. */
    internal fun isSwipeWord(token: String): Boolean {
        val state = swipeState ?: return false
        if (state.committed.isEmpty()) return false
        return token.equals(state.committed, ignoreCase = true)
    }

    /** Свайп закончился: состояние забывается. */
    fun clearSwipe() {
        // Номер свайпа растёт: расчёт, который ещё идёт, становится
        // ненужным и ничего не вставит.
        swipeGeneration.incrementAndGet()
        swipeState = null
    }

    // --- Шумовой канал --------------------------------------------------------
    /**
     * Поиск по шумовому каналу уходит в фон после каждой буквы.
     *
     * Ищется слово, которое лучше объясняет попадания пальца, чем набранное.
     * Поиск идёт в том же потоке, что и расчёт подсказок, и отменяется новой
     * буквой: пока считается старое слово, оно уже не нужно. Результат
     * кладётся в кэш — оттуда его берёт автопоправка по пробелу.
     */
    fun scheduleTouchSearch() {
        pipeline.scheduleTouchSearch()
    }

    /**
     * Исправление по касаниям для набранного слова.
     *
     * Берётся уже посчитанный результат: поиск идёт в фоне после каждой
     * буквы, а повторный поиск здесь только тратил бы время.
     */
    internal fun touchCorrection(typed: String): TouchCorrection? {
        if (typed.length < TOUCH_MIN_WORD_LENGTH) return null
        val cached = cachedTouchCorrection ?: return null
        if (cached.typed != typed || cached.word.isEmpty()) return null
        if (cached.language != service.language) return null
        if (cached.type != service.currentInputContext.type) return null
        return cached
    }

    /**
     * Насколько исправление по касаниям лучше набранного слова: в логарифмах
     * вероятности. Это же значение сравнивается с порогом из настроек.
     */
    internal fun touchGain(typed: String): Double? = touchCorrection(typed)?.gain

    /**
     * Шумовой канал: score(слово) = P(касания | слово) · P(слово | контекст).
     *
     * Кандидаты ищутся по бору лучевым поиском: на каждом шаге держится
     * лучшая полоса префиксов, из них берутся дети. Ошибки в словах стоят
     * по-разному: замена на соседнюю клавишу дешёвая, пропуск буквы и
     * лишнее нажатие дороже, перестановка соседних букв — как один промах.
     *
     * Исправление делается, только когда лучший кандидат заметно вероятнее
     * набранного слова. Свои слова пользователя не трогаем.
     */
    internal fun searchTouchCorrection(
        typed: String,
        language: Language,
        type: InputContextType,
        context: List<String>
    ): TouchCorrection? {
        val trie = trieFor(language)
        if (!trie.ready) return null
        if (typed.length < TOUCH_MIN_WORD_LENGTH) return null
        // Своё слово пользователя не исправляем.
        if (isUserWord(typed, language, type)) return null
        val model = service.touchModel
        val sampleStart = model.matchWord(typed)
        if (sampleStart < 0) return null

        val generation = touchGeneration.get()
        val dictionary = dictionaryFor(language)
        val corpus = corpusContinuations(context, language)
        val corpusTotal = corpus.values.sum()
        val userModel = userModelFor(language)
        val user = userModel.continuations(context, type)
        val userTotal = user.values.sum()
        val lambda = userModel.blendWeight(type)

        val typedScore = wordLogProbability(
            typed, dictionary.exactIndex(typed), language, type,
            corpus, corpusTotal, user, userTotal, lambda
        ) - typedTouchCost(typed, sampleStart)

        val candidates = searchTouchCandidates(trie, typed, sampleStart, generation)
        if (candidates.isEmpty()) return null
        val allowProfanity = service.profanitySuggestionsEnabled
        val threshold = touchThreshold()
        var bestWord = ""
        var bestGain = threshold
        var bestFrequency = 0.0
        for ((wordId, touchCost) in candidates) {
            val word = dictionary.wordAt(wordId) ?: continue
            if (word == typed) continue
            if (!matchesLanguage(word, language)) continue
            if (!allowProfanity && dictionary.isProfane(wordId)) continue
            val score = wordLogProbability(
                word, wordId, language, type, corpus, corpusTotal, user, userTotal, lambda
            ) - touchCost
            val gain = score - typedScore
            if (gain > bestGain) {
                bestGain = gain
                bestWord = word
                bestFrequency = dictionary.frequencyAt(wordId).toDouble()
            }
        }
        if (bestWord.isEmpty()) return null
        return TouchCorrection(typed, bestWord, bestGain, bestFrequency, language, type)
    }

    /**
     * Лучевой поиск по бору: слова, которые объясняют касания лучше всего.
     *
     * Состояние луча — узел бора, номер следующего касания и накопленная
     * стоимость. Переходы: буква против касания (совпадение или замена на
     * соседнюю клавишу), пропущенная буква, лишнее нажатие.
     *
     * Поиск идёт, пока хватает бюджета времени и пока его не отменили.
     */
    private fun searchTouchCandidates(
        trie: LexiconTrie,
        typed: String,
        sampleStart: Int,
        generation: Int
    ): Map<Int, Double> {
        val model = service.touchModel
        val sampleCount = sampleStart + typed.length
        val candidates = HashMap<Int, Double>()
        var beamSize = 1
        beamNode[0] = 0
        beamObs[0] = 0
        beamCost[0] = 0.0
        beamPrevLetter[0] = ' '
        beamPrevObs[0] = -1
        beamExtra[0] = 0
        beamSkipped[0] = 0
        val deadline = SystemClock.uptimeMillis() + TOUCH_SEARCH_BUDGET_MS

        for (depth in 0 until TOUCH_MAX_WORD_LENGTH) {
            var successors = 0
            for (index in 0 until beamSize) {
                val node = beamNode[index]
                val obs = beamObs[index]
                val cost = beamCost[index]
                val extra = beamExtra[index]
                val skipped = beamSkipped[index]

                // Лишнее нажатие: касание не относится ни к одной букве.
                if (obs < sampleCount && extra < TOUCH_MAX_EXTRA_PRESSES) {
                    addSuccessor(
                        successors++, node, obs + 1, cost + TOUCH_EXTRA_PRESS_COST,
                        ' ', -1, extra + 1, skipped
                    )
                }

                val childStart = trie.nodeChildStart[node]
                val childCount = trie.nodeChildCount[node]
                for (child in 0 until childCount) {
                    val letter = trie.childLetter[childStart + child]
                    val childNode = trie.childNode[childStart + child]
                    // Пропущенная буква: палец не попал по клавише.
                    if (skipped < TOUCH_MAX_MISSING_LETTERS) {
                        val skipCost = cost + TOUCH_MISSING_LETTER_COST
                        addSuccessor(
                            successors++, childNode, obs, skipCost, ' ', -1, extra, skipped + 1
                        )
                        collectCandidate(
                            trie, childNode, obs, skipCost, sampleCount, candidates
                        )
                    }
                    if (obs >= sampleCount) continue
                    var step = model.touchCost(letter, sampleStart + obs)
                    // Перестановка соседних букв: промах один, а не два.
                    val prevLetter = beamPrevLetter[index]
                    val prevObs = beamPrevObs[index]
                    if (prevObs >= 0 && prevObs + 1 == obs &&
                        model.sampleCharAt(sampleStart + prevObs) == letter &&
                        model.sampleCharAt(sampleStart + obs) == prevLetter
                    ) {
                        step -= TOUCH_TRANSPOSE_DISCOUNT
                    }
                    val stepCost = cost + step
                    addSuccessor(
                        successors++, childNode, obs + 1, stepCost, letter, obs, extra, skipped
                    )
                    collectCandidate(trie, childNode, obs + 1, stepCost, sampleCount, candidates)
                }
            }
            if (successors == 0) break
            beamSize = selectBeam(successors, TOUCH_BEAM_WIDTH)
            if (beamSize == 0) break
            if (SystemClock.uptimeMillis() > deadline) break
            if (generation != touchGeneration.get()) break
        }
        return candidates
    }

    /** Запомнить слово, если узел бора оказался концом слова. */
    private fun collectCandidate(
        trie: LexiconTrie,
        node: Int,
        obs: Int,
        cost: Double,
        sampleCount: Int,
        out: MutableMap<Int, Double>
    ) {
        val wordId = trie.nodeWord[node]
        if (wordId < 0) return
        // Неиспользованные касания считаем лишними нажатиями.
        val total = cost + (sampleCount - obs) * TOUCH_EXTRA_PRESS_COST
        val previous = out[wordId]
        if (previous == null || total < previous) out[wordId] = total
    }

    /** Добавить состояние в следующий слой луча. */
    private fun addSuccessor(
        index: Int,
        node: Int,
        obs: Int,
        cost: Double,
        prevLetter: Char,
        prevObs: Int,
        extra: Int,
        skipped: Int
    ) {
        if (index >= TOUCH_BEAM_CAPACITY) return
        nextNode[index] = node
        nextObs[index] = obs
        nextCost[index] = cost
        nextPrevLetter[index] = prevLetter
        nextPrevObs[index] = prevObs
        nextExtra[index] = extra
        nextSkipped[index] = skipped
    }

    /**
     * Отбор лучших состояний луча: дешёвые остаются, дорогие отбрасываются.
     */
    private fun selectBeam(count: Int, width: Int): Int {
        val total = minOf(count, TOUCH_BEAM_CAPACITY)
        for (index in 0 until total) stateOrder[index] = index
        sortStates(total)
        val selected = minOf(width, total)
        for (index in 0 until selected) {
            val source = stateOrder[index]
            beamNode[index] = nextNode[source]
            beamObs[index] = nextObs[source]
            beamCost[index] = nextCost[source]
            beamPrevLetter[index] = nextPrevLetter[source]
            beamPrevObs[index] = nextPrevObs[source]
            beamExtra[index] = nextExtra[source]
            beamSkipped[index] = nextSkipped[source]
        }
        return selected
    }

    /** Сортировка состояний по стоимости: дешёвые вперёд. */
    private fun sortStates(count: Int) {
        sortStates(0, count - 1)
    }

    private fun sortStates(low: Int, high: Int) {
        if (low >= high) return
        val pivot = nextCost[stateOrder[(low + high) ushr 1]]
        var left = low
        var right = high
        while (left <= right) {
            while (nextCost[stateOrder[left]] < pivot) left++
            while (nextCost[stateOrder[right]] > pivot) right--
            if (left <= right) {
                val swap = stateOrder[left]
                stateOrder[left] = stateOrder[right]
                stateOrder[right] = swap
                left++
                right--
            }
        }
        if (low < right) sortStates(low, right)
        if (left < high) sortStates(left, high)
    }

    /**
     * Стоимость набранного слова по касаниям: каждая буква против своего
     * касания.
     */
    private fun typedTouchCost(typed: String, sampleStart: Int): Double {
        val model = service.touchModel
        var cost = 0.0
        for (index in typed.indices) {
            cost += model.touchCost(typed[index].lowercaseChar(), sampleStart + index)
        }
        return cost
    }

    /**
     * Лог-вероятность слова по контексту: корпус и пользовательская модель.
     *
     * Слово из корпуса получает свою оценку, остальные — частотность слова
     * с откатом: в этом контексте их не ждали. Пользовательская модель
     * смешивается с корпусной по общему правилу подсказок.
     */
    private fun wordLogProbability(
        word: String,
        wordId: Int,
        language: Language,
        type: InputContextType,
        corpus: Map<Int, Double>,
        corpusTotal: Double,
        user: Map<String, Double>,
        userTotal: Double,
        lambda: Double
    ): Double {
        val corpusScore = if (wordId >= 0) (corpus[wordId] ?: 0.0) else 0.0
        val raw = if (corpusScore > 0.0) corpusScore else UNIGRAM_BACKOFF * frequencyOf(word, language)
        var logBase = ln(maxOf(raw, 1e-9))
        if (corpusTotal > 0.0) logBase -= ln(corpusTotal)

        val userScore = user[word] ?: (learnedWeight(word, language, type) * USER_WORD_SCALE)
        var logUser = ln(maxOf(userScore, 1e-9))
        if (userTotal > 0.0) logUser -= ln(userTotal)

        if (lambda <= 0.0 || user.isEmpty()) return logBase
        if (lambda >= 1.0) return logUser
        return logSumExp(ln(1.0 - lambda) + logBase, ln(lambda) + logUser)
    }

    /** Логарифм суммы двух вероятностей. */
    private fun logSumExp(first: Double, second: Double): Double {
        if (first > second) {
            return first + ln(1.0 + exp(second - first))
        }
        return second + ln(1.0 + exp(first - second))
    }

    /**
     * Продолжения контекста из корпуса: индекс слова словаря и оценка
     * Stupid Backoff.
     *
     * Продолжения берутся из самой длинной n-граммы, у которой они есть —
     * квадриграммы по трём последним словам, затем триграммы, затем
     * биграммы, — а каждый откат на уровень вниз умножает оценку на 0.4:
     * для контекста из двух слов это триграмма → биграмма ×0.4, из трёх —
     * квадриграмма → триграмма ×0.4 → биграмма ×0.16. Слов, которых
     * n-граммы не знают, здесь нет: их оценивает частота словаря.
     *
     * Уровень, недоступный для слов контекста (слова нет в словаре), из
     * лестницы выпадает: следующая за ним n-грамма становится верхней и
     * оценивается без штрафа.
     *
     * Нейросеть здесь не участвует: она отдельным источником оценивает тот
     * же набор кандидатов, а смешивает их конвейер.
     */
    internal fun corpusContinuations(
        context: List<String>,
        language: Language
    ): Map<Int, Double> {
        val pool = corpusPool(context, language)
        if (pool.entries.isEmpty()) return emptyMap()
        val result = LinkedHashMap<Int, Double>(pool.entries.size)
        for (entry in pool.entries) {
            result[entry.index] = entry.score
        }
        return result
    }

    /**
     * Пул продолжений контекста: оценки слов и уровень n-граммы.
     *
     * Уровень нужен для сравнения двух написаний одного слова: «все» и
     * «всё» сравниваются на том уровне, где найдены продолжения контекста.
     */
    internal fun corpusPool(context: List<String>, language: Language): NgramPool {
        val dictionary = dictionaryFor(language)
        val store = ngramStoreFor(language)
        if (context.isEmpty() || !store.isReady || !dictionary.isReady) {
            return NgramPool(0, emptyList())
        }
        val lastId = dictionary.exactIndex(context.last())
        if (lastId < 0) return NgramPool(0, emptyList())
        val previousId = context.getOrNull(context.size - 2)
            ?.let { dictionary.exactIndex(it) } ?: -1
        val beforePreviousId = context.getOrNull(context.size - 3)
            ?.let { dictionary.exactIndex(it) } ?: -1
        return store.continuations(beforePreviousId, previousId, lastId)
    }

    /**
     * Оценки нейросети для кандидатов: по одному числу на кандидата.
     *
     * Возвращает null, если модель не готова, отключилась или не уложилась
     * в бюджет: тогда конвейер оставляет оценки одних n-грамм.
     */
    internal fun neuralProbabilities(
        context: List<String>,
        language: Language,
        candidates: List<Int>
    ): FloatArray? {
        if (candidates.isEmpty()) return null
        if (!service.neuralSuggestionsEnabled) return null
        val neural = neuralFor(language)
        if (!neural.isReady) return null
        return neural.score(context, candidates, dictionaryFor(language))
    }

    /** Порог исправления по касаниям: настраивается в настройках. */
    internal fun touchThreshold(): Double {
        val tenths = try {
            service.prefs.getInt(PREF_TOUCH_THRESHOLD, DEFAULT_TOUCH_THRESHOLD_TENTHS)
        } catch (_: Throwable) {
            DEFAULT_TOUCH_THRESHOLD_TENTHS
        }
        return (tenths / 10.0).coerceIn(0.5, 12.0)
    }

    /** Бор слов для языка. */
    private fun trieFor(language: Language): LexiconTrie =
        if (language == Language.RU) trieRu else trieEn

    // --- Пользовательская модель ----------------------------------------------

    /** Модель пользователя для языка. */
    internal fun userModelFor(language: Language): UserModel =
        if (language == Language.RU) userModelRu else userModelEn

    /**
     * Готовит модели к работе: читает их с диска, если файл изменился извне —
     * так подхватываются импорт и очистка выученного из настроек.
     */
    private fun ensureUserModelReady() {
        userModelRu.reloadIfChanged()
        userModelEn.reloadIfChanged()
    }

    /**
     * Слова, выученные пользователем: слово и его вес с учётом затухания.
     *
     * Берутся из среза текущего контекста: в чатах — то, что писали в чатах,
     * в заметках — своё.
     */
    private fun learnedWords(
        language: Language,
        type: InputContextType
    ): List<Pair<String, Double>> = userModelFor(language).words(type)

    /** Вес слова в модели пользователя. */
    private fun learnedWeight(
        word: String,
        language: Language,
        type: InputContextType
    ): Double = userModelFor(language).wordWeight(word, type)

    /**
     * Старое обучение лежало в настройках: теперь его ведёт пользовательская
     * модель, поэтому старые записи вычищаются, а не переносятся.
     */
    private fun migrateLegacyLearning() {
        val prefs = service.prefs
        if (prefs.getBoolean(MIGRATED_KEY, false)) return
        val editor = prefs.edit()
        var removed = 0
        for (key in prefs.all.keys) {
            if (LEGACY_LEARNING_PREFIXES.any { key.startsWith(it) }) {
                editor.remove(key)
                removed++
            }
        }
        editor.putBoolean(MIGRATED_KEY, true).apply()
        if (removed > 0) {
            Diag.i("KB", "старое обучение из настроек вычищено", "removed" to removed)
        }
    }


}
