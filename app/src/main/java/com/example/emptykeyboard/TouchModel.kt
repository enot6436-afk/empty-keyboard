package com.example.emptykeyboard

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max

/**
 * Модель касаний: как пользователь попадает по клавишам.
 *
 * Для каждой клавиши ведётся гауссиана вокруг её центра: смещение пальца
 * (скользящее среднее попаданий) и разброс вокруг этого смещения. Смещение
 * и разброс считаются отдельно для портретной и ландшафтной ориентации:
 * в них клавиатура устроена по-разному, и палец ведёт себя иначе.
 *
 * Модель отвечает на вопрос «насколько вероятно, что палец целился именно
 * в эту букву, если он нажал вот эту». За точку прицеливания берётся центр
 * клавиши со смещением пальца, а расстояние от точки касания до него
 * сравнивается с разбросом по этой клавише. Соседняя клавиша остаётся
 * возможной — палец иногда соскальзывает, — но далёкая уже почти невозможна.
 *
 * Каждое нажатие клавиши попадает в буфер текущего слова: буква и координаты
 * касания относительно центра клавиши. Буфер переиспользуется, поэтому ввод
 * не замедляется — в него только пишутся числа, без новых объектов.
 */
internal class TouchModel {

    companion object {
        /** Сколько касаний удерживается в буфере текущего слова. */
        const val WORD_CAPACITY = 48

        /** Сколько мест в таблицах модели отведено под буквы раскладок. */
        const val ALPHABET_SIZE = 64

        /** Разброс по умолчанию, пока своих попаданий мало: 22% ширины клавиши. */
        const val DEFAULT_SPREAD = 0.22f

        /** Ниже этого разброс не опускается: 8% ширины клавиши. */
        const val MIN_SPREAD = 0.08f

        /** Сколько попаданий нужно, чтобы поверить своему разбросу. */
        const val SPREAD_TRUST = 4

        /** Доля промахов: палец целится в одну букву, а попадает в соседнюю. */
        const val SLIP_RATE = 0.22f

        /** Разброс промаха: 45% ширины клавиши. */
        const val SLIP_SPREAD = 0.45f

        /** Доля обновления смещения пальца. */
        const val BIAS_LEARNING = 0.12f

        /** Доля обновления разброса. */
        const val SPREAD_LEARNING = 0.08f

        /** Стоимость буквы, которой нет на клавиатуре: 3. */
        const val UNKNOWN_LETTER_COST = 3.0

        /**
         * Индекс буквы в таблицах модели, -1 для чужих символов.
         *
         * Английские буквы идут с нуля, русские — следом, «ё» — последней.
         */
        fun indexOf(char: Char): Int {
            val code = char.code
            return when {
                code in 97..122 -> code - 97
                code in 1072..1103 -> 26 + (code - 1072)
                code == 1105 -> 58
                else -> -1
            }
        }
    }

    /**
     * Модель одной ориентации: геометрия клавиш и статистика попаданий.
     *
     * Всё хранится в массивах по индексу буквы: обращений к HashMap с
     * упаковкой символов в луче поиска быть не должно.
     */
    private class Orientation {
        val centerX = FloatArray(ALPHABET_SIZE)
        val centerY = FloatArray(ALPHABET_SIZE)
        val keyWidth = FloatArray(ALPHABET_SIZE)
        val keyHeight = FloatArray(ALPHABET_SIZE)
        val known = BooleanArray(ALPHABET_SIZE)
        val hits = IntArray(ALPHABET_SIZE)
        val biasX = FloatArray(ALPHABET_SIZE)
        val biasY = FloatArray(ALPHABET_SIZE)
        val deviationX = FloatArray(ALPHABET_SIZE)
        val deviationY = FloatArray(ALPHABET_SIZE)
    }

    private val portrait = Orientation()
    private val landscape = Orientation()

    /** Ландшафтная ориентация: у модели своя геометрия и свои попадания. */
    private var landscapeMode = false

    /** Буфер касаний текущего слова: буква и точка касания. */
    private val sampleChar = CharArray(WORD_CAPACITY)
    private val sampleDx = FloatArray(WORD_CAPACITY)
    private val sampleDy = FloatArray(WORD_CAPACITY)
    private val sampleX = FloatArray(WORD_CAPACITY)
    private val sampleY = FloatArray(WORD_CAPACITY)

    /** Сколько касаний в буфере: читается из фонового потока. */
    @Volatile
    private var sampleCount = 0

    /** Смена ориентации: дальше работает другая модель попаданий. */
    fun setLandscape(landscape: Boolean) {
        if (landscapeMode == landscape) return
        landscapeMode = landscape
        clearWord()
    }

    fun isLandscape(): Boolean = landscapeMode

    private fun active(): Orientation = if (landscapeMode) landscape else portrait

    /**
     * Геометрия клавиши: центр и размер в пикселях экрана.
     *
     * Геометрия меняется при перестроении клавиатуры и при смене ориентации,
     * поэтому обновляется каждый раз, когда клавиша нажата.
     */
    fun updateGeometry(
        char: Char,
        centerX: Float,
        centerY: Float,
        width: Float,
        height: Float
    ) {
        val index = indexOf(char)
        if (index < 0 || width <= 0f || height <= 0f) return
        val model = active()
        model.centerX[index] = centerX
        model.centerY[index] = centerY
        model.keyWidth[index] = width
        model.keyHeight[index] = height
        model.known[index] = true
    }

    /**
     * Касание клавиши: попадание запоминается, координаты кладутся в буфер
     * текущего слова.
     *
     * Вызывается после ввода символа: буфер заполняется, но ввод от этого
     * не ждёт — считается только несколько чисел.
     */
    fun record(
        char: Char,
        centerX: Float,
        centerY: Float,
        width: Float,
        height: Float,
        touchX: Float,
        touchY: Float
    ) {
        val index = indexOf(char)
        if (index < 0 || width <= 0f || height <= 0f) return
        val model = active()
        model.centerX[index] = centerX
        model.centerY[index] = centerY
        model.keyWidth[index] = width
        model.keyHeight[index] = height
        model.known[index] = true

        // Попадание относительно центра клавиши: в долях её ширины и высоты.
        val dx = (touchX - centerX) / width
        val dy = (touchY - centerY) / height

        val hits = model.hits[index]
        if (hits == 0) {
            model.biasX[index] = dx
            model.biasY[index] = dy
            model.deviationX[index] = DEFAULT_SPREAD
            model.deviationY[index] = DEFAULT_SPREAD
        } else {
            val biasX = model.biasX[index] + BIAS_LEARNING * (dx - model.biasX[index])
            val biasY = model.biasY[index] + BIAS_LEARNING * (dy - model.biasY[index])
            model.biasX[index] = biasX
            model.biasY[index] = biasY
            model.deviationX[index] += SPREAD_LEARNING * (abs(dx - biasX) - model.deviationX[index])
            model.deviationY[index] += SPREAD_LEARNING * (abs(dy - biasY) - model.deviationY[index])
        }
        model.hits[index] = hits + 1

        appendSample(char, dx, dy, touchX, touchY)
    }

    /** Добавить касание в буфер слова: старые вытесняются, новых объектов нет. */
    private fun appendSample(
        char: Char,
        dx: Float,
        dy: Float,
        touchX: Float,
        touchY: Float
    ) {
        if (sampleCount == WORD_CAPACITY) {
            System.arraycopy(sampleChar, 1, sampleChar, 0, WORD_CAPACITY - 1)
            System.arraycopy(sampleDx, 1, sampleDx, 0, WORD_CAPACITY - 1)
            System.arraycopy(sampleDy, 1, sampleDy, 0, WORD_CAPACITY - 1)
            System.arraycopy(sampleX, 1, sampleX, 0, WORD_CAPACITY - 1)
            System.arraycopy(sampleY, 1, sampleY, 0, WORD_CAPACITY - 1)
            sampleCount--
        }
        sampleChar[sampleCount] = char
        sampleDx[sampleCount] = dx
        sampleDy[sampleCount] = dy
        sampleX[sampleCount] = touchX
        sampleY[sampleCount] = touchY
        sampleCount++
    }

    /** Забыть касания текущего слова: слово кончилось. */
    fun clearWord() {
        sampleCount = 0
    }

    /** Сколько касаний сейчас в буфере. */
    fun bufferedSamples(): Int = sampleCount

    /**
     * Совпадает ли буфер с набранным словом.
     *
     * Возвращает индекс первого касания слова или -1, если буфер этому
     * слову не соответствует: тогда попаданий нет и исправлять нечего.
     */
    fun matchWord(word: String): Int {
        if (word.isEmpty() || word.length > sampleCount) return -1
        val start = sampleCount - word.length
        for (index in word.indices) {
            val letter = word[index]
            if (!letter.isLetter()) return -1
            if (sampleChar[start + index] != letter.lowercaseChar()) return -1
        }
        return start
    }

    /** Буква, нажатая в этом касании. */
    fun sampleCharAt(index: Int): Char = sampleChar[index]

    /** Смещение касания относительно центра нажатой клавиши. */
    fun sampleDxAt(index: Int): Float = sampleDx[index]

    /** Смещение касания относительно центра нажатой клавиши. */
    fun sampleDyAt(index: Int): Float = sampleDy[index]

    /**
     * Издержки касания, если палец целился в [intended].
     *
     * Считается смесь двух предположений: палец попал в свою клавишу (узкий
     * разброс по этой клавише) или соскальзнул на соседнюю (широкий разброс).
     * Поэтому соседняя буква остаётся возможной, а далёкая — почти нет.
     *
     * Все издержки положительны и сравнимы: так их можно складывать с
     * издержками пропущенных букв и лишних нажатий.
     */
    fun touchCost(intended: Char, sampleIndex: Int): Double {
        val index = indexOf(intended)
        if (index < 0) return UNKNOWN_LETTER_COST
        val model = active()
        if (!model.known[index]) return UNKNOWN_LETTER_COST
        val width = model.keyWidth[index]
        val height = model.keyHeight[index]
        if (width <= 0f || height <= 0f) return UNKNOWN_LETTER_COST

        // Куда палец целился: центр клавиши со смещением пальца.
        val aimX = model.centerX[index] + model.biasX[index] * width
        val aimY = model.centerY[index] + model.biasY[index] * height
        val dx = sampleX[sampleIndex] - aimX
        val dy = sampleY[sampleIndex] - aimY

        val sigmaX = spreadX(model, index) * width
        val sigmaY = spreadY(model, index) * height
        val own = 0.5 * (dx * dx / (sigmaX * sigmaX) + dy * dy / (sigmaY * sigmaY))

        val slipX = SLIP_SPREAD * width
        val slipY = SLIP_SPREAD * height
        val slip = 0.5 * (dx * dx / (slipX * slipX) + dy * dy / (slipY * slipY))

        val probability = (1.0 - SLIP_RATE) * exp(-own) + SLIP_RATE * exp(-slip)
        return -ln(max(probability, 1e-9))
    }

    /** Свой разброс по клавише: пока попаданий мало, верим общему. */
    private fun spreadX(model: Orientation, index: Int): Float {
        if (model.hits[index] < SPREAD_TRUST) return DEFAULT_SPREAD
        return max(model.deviationX[index] / 0.8f, MIN_SPREAD)
    }

    private fun spreadY(model: Orientation, index: Int): Float {
        if (model.hits[index] < SPREAD_TRUST) return DEFAULT_SPREAD
        return max(model.deviationY[index] / 0.8f, MIN_SPREAD)
    }

    /** Сколько попаданий по клавише: по этому видно, доверять ли разбросу. */
    fun hitsFor(char: Char): Int {
        val index = indexOf(char)
        if (index < 0) return 0
        return active().hits[index]
    }
}
