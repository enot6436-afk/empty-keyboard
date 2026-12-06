package com.example.emptykeyboard

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import com.example.emptykeyboard.EmptyKeyboardService.Language
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Метрика сравнения формы пути.
 *
 * Фреше строже: у путей есть порядок точек, и расстояние между ними не
 * больше всего на всём пути. DTW мягче: путь растягивается под другой, и
 * сравнивается средняя цена шага.
 */
internal enum class SwipeMetric {
    FRECHET,
    DTW
}

/**
 * Настройки свайп-ввода: метрика, пороги и пределы расчёта.
 *
 * Здесь всё, что влияет на отбор кандидатов: одна точка настроек вместо
 * разбросанных по коду констант.
 */
internal object SwipeConfig {

    /** Метрика сравнения формы пути. */
    val METRIC = SwipeMetric.FRECHET

    /**
     * Порог приёмки по расстоянию Фреше: доля длины пути, которую путь
     * может не совпасть с идеальным.
     */
    const val ACCEPT_FRECHET = 0.55f

    /**
     * Порог приёмки по DTW: средняя цена шага в долях длины пути.
     */
    const val ACCEPT_DTW = 0.28f

    /** Масса лучшего кандидата свайпа: у остальных она меньше. */
    const val MASS_BASE = 6.0

    /** Сколько точек в ресэмплированном пути. */
    const val RESAMPLE_POINTS = 32

    /** Сколько клавиш должен пройти палец, чтобы это был свайп. */
    const val SWIPE_MIN_KEY_UNITS = 2.2f

    /**
     * Сколько разных букв должен задеть палец.
     *
     * Прокатка пальца при обычной печати задевает одну-две соседние клавиши,
     * и раньше этого хватало, чтобы вставить случайное слово. Осознанный
     * свайп проходит минимум по трём разным буквам.
     */
    const val SWIPE_MIN_DISTINCT_LETTERS = 3

    /**
     * Порог, после которого жест считается свайпом для отмены удержания.
     *
     * Ниже порога распознавания: удержание не должно открывать панель
     * посреди уверенного свайпа, но короткое касание с дрожанием пальца
     * свайпом ещё не становится.
     */
    const val SWIPE_ARM_KEY_UNITS = 1.5f

    /**
     * Насколько жест должен разойтись по экрану, в клавишах.
     *
     * Длина пути суммирует каждое микродвижение, поэтому у долгого касания
     * с дрожанием она может вырасти, хотя палец никуда не ушёл. Размах
     * пути такого обмана не допускает: слово вводится, только если палец
     * действительно прошёл по клавиатуре.
     */
    const val SWIPE_MIN_SPAN_KEY_UNITS = 1.8f

    /**
     * Размах, до которого жест считается коротким.
     *
     * Для короткого жеста слово принимается строже: именно такие жесты
     * чаще всего оказываются прокаткой пальца, а не осознанным свайпом.
     */
    const val SWIPE_SHORT_SPAN_KEY_UNITS = 2.6f

    /** Во сколько раз строже порог распознавания для короткого жеста. */
    const val SHORT_ACCEPT_FACTOR = 0.8f

    /**
     * Размах, после которого жест точно осознанный.
     *
     * Только такой свайп без найденного слова вводит пройденные буквы:
     * у короткого жеста запасной ввод буквами выглядел бы как случайный
     * набор символов посреди печати.
     */
    const val SWIPE_DELIBERATE_SPAN_KEY_UNITS = 3.0f

    /**
     * Минимальная направленность жеста: доля чистого смещения от размаха.
     *
     * Возвратная прокатка (палец съехал на пару клавиш и вернулся) даёт
     * большой размах, но почти нулевое смещение от первой точки к последней.
     * У настоящего свайпа смещение близко к размаху, поэтому такой жест
     * проходит порог, а возвратный — нет.
     */
    const val SWIPE_MIN_FORWARD_RATIO = 0.55f

    /** Бюджет распознавания в фоне, миллисекунды. */
    const val RECOGNITION_BUDGET_MS = 30L

    /** Сколько кандидатов уходит из распознавания в конвейер. */
    const val MAX_CANDIDATES = 12

    /**
     * На сколько букв слово может быть длиннее, чем число пройденных клавиш.
     *
     * Палец иногда проходит мимо буквы, и тогда пройденных клавиш меньше,
     * чем букв в слове.
     */
    const val MAX_LENGTH_SLACK = 2

    /**
     * Максимальное расстояние между соседними буквами слова, в клавишах.
     *
     * Дальше этого буквы не разойдутся: по такой длине пути слово длинным
     * быть не может.
     */
    const val MAX_LETTER_SPAN = 3.5f

    /** Сколько слов словаря попадает в лексикон свайпа. */
    const val LEXICON_WORDS = 25000

    /** Минимальная длина слова свайпа. */
    const val MIN_WORD_LENGTH = 2

    /** Максимальная длина слова свайпа. */
    const val MAX_WORD_LENGTH = 16

    /** Нижняя граница масштаба, в который приводится жест. */
    const val MIN_SCALE = 0.5f

    /** Верхняя граница масштаба, в который приводится жест. */
    const val MAX_SCALE = 2.0f

    /** Порог приёмки кандидата для текущей метрики. */
    fun acceptLimit(): Float =
        if (METRIC == SwipeMetric.FRECHET) ACCEPT_FRECHET else ACCEPT_DTW
}

/**
 * Форма пути: расстояния между двумя ломаными.
 *
 * Обе метрики считаются по ломаным с одинаковым числом точек: пути
 * ресэмплируются заранее, поэтому сравнивается форма, а не скорость
 * пальца.
 */
internal object SwipeShape {

    /** Расстояние между формами по метрике из настроек. */
    fun distance(
        metric: SwipeMetric,
        ax: FloatArray,
        ay: FloatArray,
        bx: FloatArray,
        by: FloatArray,
        limit: Float
    ): Float = when (metric) {
        SwipeMetric.FRECHET -> frechet(ax, ay, bx, by, limit)
        SwipeMetric.DTW -> dtw(ax, ay, bx, by, limit)
    }

    /**
     * Расстояние Фреше: насколько пути расходятся по всей длине.
     *
     * Считается динамикой по строкам: значение в ячейке — это максимум из
     * расстояния между точками и лучшего из трёх путей до неё. Расчёт
     * останавливается рано, если строка целиком дальше [limit]: дальше
     * расстояние только растёт.
     */
    fun frechet(
        ax: FloatArray,
        ay: FloatArray,
        bx: FloatArray,
        by: FloatArray,
        limit: Float
    ): Float {
        val n = ax.size
        val m = bx.size
        if (n == 0 || m == 0) return Float.MAX_VALUE
        var previous = FloatArray(m)
        var current = FloatArray(m)
        var value = distance(ax[0], ay[0], bx[0], by[0])
        previous[0] = value
        for (j in 1 until m) {
            value = max(value, distance(ax[0], ay[0], bx[j], by[j]))
            previous[j] = value
        }
        for (i in 1 until n) {
            current[0] = max(previous[0], distance(ax[i], ay[i], bx[0], by[0]))
            var rowMinimum = current[0]
            for (j in 1 until m) {
                val d = distance(ax[i], ay[i], bx[j], by[j])
                val best = min(previous[j], min(previous[j - 1], current[j - 1]))
                val cell = max(d, best)
                current[j] = cell
                if (cell < rowMinimum) rowMinimum = cell
            }
            // Строка целиком дальше порога: итоговое расстояние тоже дальше.
            if (rowMinimum > limit) return Float.MAX_VALUE
            val swap = previous
            previous = current
            current = swap
        }
        return previous[m - 1]
    }

    /**
     * Динамическое выравнивание времени: путь растягивается под другой.
     *
     * Возвращается средняя цена шага: так расстояние сравнимо с расстоянием
     * Фреше, которое тоже измеряется в долях длины пути.
     */
    fun dtw(
        ax: FloatArray,
        ay: FloatArray,
        bx: FloatArray,
        by: FloatArray,
        limit: Float
    ): Float {
        val n = ax.size
        val m = bx.size
        if (n == 0 || m == 0) return Float.MAX_VALUE
        var previous = FloatArray(m)
        var current = FloatArray(m)
        previous[0] = distance(ax[0], ay[0], bx[0], by[0])
        for (j in 1 until m) {
            previous[j] = previous[j - 1] + distance(ax[0], ay[0], bx[j], by[j])
        }
        for (i in 1 until n) {
            current[0] = previous[0] + distance(ax[i], ay[i], bx[0], by[0])
            for (j in 1 until m) {
                val d = distance(ax[i], ay[i], bx[j], by[j])
                current[j] = d + min(previous[j], min(current[j - 1], previous[j - 1]))
            }
            val swap = previous
            previous = current
            current = swap
        }
        val steps = (n + m) / 2f
        val average = previous[m - 1] / steps
        if (average > limit) return Float.MAX_VALUE
        return average
    }

    /** Расстояние между двумя точками. */
    private fun distance(ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = ax - bx
        val dy = ay - by
        return hypot(dx, dy)
    }
}

/**
 * Решейпер пути: точки ломаной на равных расстояниях.
 *
 * Палец идёт по буквам с разной скоростью, а сравнивать надо форму. Путь
 * делится на равные по длине части, и каждая часть получает свою точку.
 */
internal object SwipeResampler {

    /**
     * Пересчитать путь в [outCount] точек, равномерных по длине.
     */
    fun resample(
        xs: FloatArray,
        ys: FloatArray,
        count: Int,
        outX: FloatArray,
        outY: FloatArray,
        outCount: Int
    ) {
        if (count <= 0 || outCount <= 0) return
        if (count == 1 || outCount == 1) {
            fill(outX, outY, outCount, xs[0], ys[0])
            return
        }
        var total = 0f
        for (index in 1 until count) {
            total += segmentLength(xs, ys, index - 1)
        }
        if (total <= 0f) {
            fill(outX, outY, outCount, xs[0], ys[0])
            return
        }
        // Идём по участкам ломаной, не создавая массивов.
        var segment = 0
        var segmentStart = 0f
        for (index in 0 until outCount) {
            val target = total * index / (outCount - 1)
            while (segment < count - 2) {
                val next = segmentStart + segmentLength(xs, ys, segment)
                if (next >= target) break
                segmentStart = next
                segment++
            }
            val length = segmentLength(xs, ys, segment)
            val t = if (length > 0f) (target - segmentStart) / length else 0f
            outX[index] = xs[segment] + (xs[segment + 1] - xs[segment]) * t
            outY[index] = ys[segment] + (ys[segment + 1] - ys[segment]) * t
        }
    }

    /** Длина участка ломаной. */
    fun segmentLength(xs: FloatArray, ys: FloatArray, index: Int): Float =
        hypot(xs[index + 1] - xs[index], ys[index + 1] - ys[index])

    /** Длина всего пути. */
    fun polylineLength(xs: FloatArray, ys: FloatArray, count: Int): Float {
        var total = 0f
        for (index in 1 until count) {
            total += segmentLength(xs, ys, index - 1)
        }
        return total
    }

    private fun fill(outX: FloatArray, outY: FloatArray, count: Int, x: Float, y: Float) {
        for (index in 0 until count) {
            outX[index] = x
            outY[index] = y
        }
    }
}

/**
 * Геометрия буквенных клавиш: центры и ширина.
 *
 * По ней строится идеальный путь слова: центры клавиш, по которым палец
 * шёл бы, печатая это слово.
 */
internal class SwipeKeyGeometry(
    val letters: CharArray,
    val centerX: FloatArray,
    val centerY: FloatArray,
    val keyWidth: FloatArray
) {

    private val index: HashMap<Char, Int> = HashMap()

    init {
        for (position in letters.indices) {
            index[letters[position]] = position
        }
    }

    /** Индекс буквы в таблицах, -1 если такой клавиши нет. */
    fun indexOf(char: Char): Int = index[char] ?: -1

    /** Средняя ширина клавиши: по ней считается длина жеста в клавишах. */
    val averageKeyWidth: Float
        get() {
            if (keyWidth.isEmpty()) return 0f
            var total = 0f
            for (width in keyWidth) total += width
            return total / keyWidth.size
        }
}

/**
 * Кандидат свайп-ввода: слово и насколько его форма совпала с жестом.
 *
 * [distance] — расстояние формы в долях длины пути: ноль означает точное
 * совпадение, а единица — путь разошёлся на всю свою длину.
 */
internal data class SwipeCandidate(
    val word: String,
    val distance: Float,
    val frequency: Int
)

/**
 * Жест свайпа: ресэмплированный путь и пройденные клавиши.
 *
 * Путь уже приведён к [SwipeConfig.RESAMPLE_POINTS] точкам, поэтому в фоне
 * сравниваются только формы.
 */
internal class SwipeGesture(
    val x: FloatArray,
    val y: FloatArray,
    val firstLetter: Char,
    val lastLetter: Char,
    val crossedCount: Int,
    val lengthPx: Float,
    /** Буквы, по которым прошёл палец: запасной вариант, если слово не найдено. */
    val letters: CharArray,
    /** Размах пути по экрану: по нему видно, свайп это или прокатка пальца. */
    val spanPx: Float = 0f,
    /** Жест длинный настолько, что пройденные буквы точно введены намеренно. */
    val deliberate: Boolean = true
)

/**
 * Лексикон свайп-ввода: слова, разложенные по первой и последней букве.
 *
 * Быстрый отбор: слово подходит по жесту только тогда, когда начинается с
 * клавиши, откуда палец начал, и кончается клавишей, где палец остановился.
 * Слова с такими концами лежат рядом, и перебирать их дёшево.
 */
internal class SwipeLexicon {

    private var words: Array<String> = emptyArray()
    private var letters: Array<CharArray> = emptyArray()
    private var frequencies: IntArray = IntArray(0)
    private var groups: HashMap<Int, IntArray> = HashMap()
    private var starts: HashMap<Int, IntArray> = HashMap()

    /** Сколько слов в лексиконе. */
    val size: Int
        get() = words.size

    /**
     * Собрать лексикон из слов словаря.
     *
     * В лексикон идут только слова нужной раскладки: чужая буква не имеет
     * клавиши, и путь по ней построить нельзя.
     */
    fun build(entries: List<DictionaryText>, isLetter: (Char) -> Boolean) {
        val kept = ArrayList<DictionaryText>(entries.size)
        for (entry in entries) {
            val word = entry.word
            if (word.length < SwipeConfig.MIN_WORD_LENGTH) continue
            if (word.length > SwipeConfig.MAX_WORD_LENGTH) continue
            var fits = true
            for (char in word) {
                if (!isLetter(char)) {
                    fits = false
                    break
                }
            }
            if (!fits) continue
            kept.add(entry)
        }
        // Частые слова вперёд: при отборе лишние отбрасываются с конца.
        kept.sortByDescending { it.frequency }
        words = Array(kept.size) { kept[it].word }
        frequencies = IntArray(kept.size) { kept[it].frequency }
        letters = Array(kept.size) { position ->
            val word = kept[position].word
            CharArray(word.length) { word[it].lowercaseChar() }
        }
        val buckets = HashMap<Int, MutableList<Int>>()
        val starts = HashMap<Int, MutableList<Int>>()
        for (position in words.indices) {
            val word = words[position]
            val first = word[0].lowercaseChar()
            val last = word[word.length - 1].lowercaseChar()
            buckets.getOrPut(groupKey(first, last)) { ArrayList() }.add(position)
            starts.getOrPut(first.code) { ArrayList() }.add(position)
        }
        groups = HashMap(buckets.size * 2)
        for ((key, bucket) in buckets) {
            groups[key] = bucket.toIntArray()
        }
        this.starts = HashMap(starts.size * 2)
        for ((key, bucket) in starts) {
            this.starts[key] = bucket.toIntArray()
        }
    }

    /** Слова, начинающиеся с одной буквы: запасной отбор по первой букве. */
    fun startingWith(first: Char): IntArray = starts[first.code] ?: IntArray(0)

    /** Слова, начинающиеся с одной буквы и кончающиеся другой. */
    fun group(first: Char, last: Char): IntArray = groups[groupKey(first, last)] ?: IntArray(0)

    /** Слово по индексу в лексиконе. */
    fun word(index: Int): String = words[index]

    /** Буквы слова по индексу в лексиконе. */
    fun letters(index: Int): CharArray = letters[index]

    /** Частота слова по индексу в лексиконе. */
    fun frequency(index: Int): Int = frequencies[index]

    companion object {
        /** Ключ группы: две буквы в одно число. */
        fun groupKey(first: Char, last: Char): Int = first.code * 1024 + last.code
    }
}

/**
 * Свайп-ввод: слово вводится путём пальца по буквам.
 *
 * Движок держит три вещи: траекторию жеста, геометрию клавиш и лексикон
 * слов. Траектория пишется на главном потоке, распознавание идёт в своём
 * фоновом потоке и никогда не ждёт конвейер подсказок.
 */
internal class SwipeEngine(private val service: EmptyKeyboardService) {

    companion object {
        private const val TAG = "SWIPE"

        /** Ёмкость буфера траектории: точек пути. */
        const val PATH_CAPACITY = 512

        /** Ёмкость списка пройденных клавиш. */
        const val CROSSED_CAPACITY = 64

        /** Прозрачность следа пальца. */
        const val TRAIL_ALPHA = 190
    }

    // --- траектория жеста ----------------------------------------------------

    private val pathX = FloatArray(PATH_CAPACITY)
    private val pathY = FloatArray(PATH_CAPACITY)
    private var pathCount = 0
    private var pathLength = 0f
    private var pathMinX = 0f
    private var pathMaxX = 0f
    private var pathMinY = 0f
    private var pathMaxY = 0f

    // --- пройденные клавиши --------------------------------------------------

    private val crossed = CharArray(CROSSED_CAPACITY)
    private var crossedCount = 0
    private var currentLetter = ' '
    private var lastSwitchX = 0f
    private var lastSwitchY = 0f

    /** Ближайшая к точке буква и расстояние до её центра. */
    private var nearestChar = ' '
    private var nearestDistance = Float.MAX_VALUE

    // --- геометрия и лексикон ------------------------------------------------

    private var geometry: SwipeKeyGeometry? = null
    private var geometryDirty = true
    private var lexiconRu: SwipeLexicon? = null
    private var lexiconEn: SwipeLexicon? = null

    // --- рабочие буферы распознавания ---------------------------------------

    private val templateX = FloatArray(SwipeConfig.MAX_WORD_LENGTH)
    private val templateY = FloatArray(SwipeConfig.MAX_WORD_LENGTH)
    private var templateCount = 0
    private val resampledX = FloatArray(SwipeConfig.RESAMPLE_POINTS)
    private val resampledY = FloatArray(SwipeConfig.RESAMPLE_POINTS)
    private val normX = FloatArray(SwipeConfig.RESAMPLE_POINTS)
    private val normY = FloatArray(SwipeConfig.RESAMPLE_POINTS)

    // --- рисование следа ------------------------------------------------------

    private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val trailPath = Path()
    private val trailLocation = IntArray(2)

    /**
     * Фоновый поток распознавания.
     *
     * Свой поток: расчёт свайпа не должен задерживать подсказки, а подсказки
     * не должны ждать расчёта свайпа.
     */
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "swipe-type").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY + 1
        }
    }

    // --- геометрия ------------------------------------------------------------

    /** Клавиатура перестроилась: геометрия клавиш протухла. */
    fun invalidateGeometry() {
        geometryDirty = true
    }

    /**
     * Лексикон свайпа для языка: частотная верхушка словаря.
     *
     * Собирается в фоне вместе со словарём: ввод букв его не ждёт.
     */
    fun buildLexicon(dictionary: WordDictionary, language: Language) {
        if (!dictionary.isReady) return
        try {
            val indices = dictionary.topIndices(SwipeConfig.LEXICON_WORDS)
            if (indices.isEmpty()) return
            val entries = dictionary.textsAt(indices)
            setLexicon(entries, language)
        } catch (t: Throwable) {
            Diag.e(TAG, "лексикон свайпа не собран", t)
        }
    }

    /**
     * Лексикон свайпа из готового списка слов.
     *
     * Так его собирает и проверка на JVM: там нет словаря из assets, а
     * слова задаются руками.
     */
    internal fun setLexicon(entries: List<DictionaryText>, language: Language) {
        val lexicon = SwipeLexicon()
        lexicon.build(entries, letterFilter(language))
        if (language == Language.RU) lexiconRu = lexicon else lexiconEn = lexicon
        Diag.i(
            TAG, "лексикон свайпа готов",
            "language" to language,
            "words" to lexicon.size
        )
    }

    /**
     * Геометрия клавиш задаётся руками: так проверка на JVM обходится без
     * телефона.
     */
    internal fun setGeometry(value: SwipeKeyGeometry?) {
        geometry = value
        geometryDirty = false
    }

    /** Лексикон языка, если он уже собран. */
    internal fun lexiconFor(language: Language): SwipeLexicon? =
        if (language == Language.RU) lexiconRu else lexiconEn

    /** Только буквы раскладки: у остальных символов нет клавиши. */
    private fun letterFilter(language: Language): (Char) -> Boolean = when (language) {
        Language.RU -> { char -> char in 'а'..'я' || char == 'ё' }
        Language.EN -> { char -> char in 'a'..'z' }
    }

    /**
     * Геометрия буквенных клавиш: центры и ширина.
     *
     * Снимается с видимых клавиш: у скрытых страниц размеры нулевые, и в
     * геометрию они не попадают.
     */
    private fun refreshGeometry() {
        if (!geometryDirty && geometry != null) return
        geometryDirty = false
        geometry = captureGeometry()
    }

    private fun captureGeometry(): SwipeKeyGeometry? {
        val entries = service.keyEntries
        val letters = ArrayList<Char>(entries.size)
        val centersX = ArrayList<Float>(entries.size)
        val centersY = ArrayList<Float>(entries.size)
        val widths = ArrayList<Float>(entries.size)
        val location = IntArray(2)
        for (entry in entries) {
            val spec = entry.spec
            if (spec.type != KeyRole.LETTER) continue
            val button = entry.button
            if (!button.isShown || button.width <= 0 || button.height <= 0) continue
            val letter = letterOf(spec) ?: continue
            button.getLocationOnScreen(location)
            letters.add(letter)
            centersX.add(location[0] + button.width / 2f)
            centersY.add(location[1] + button.height / 2f)
            widths.add(button.width.toFloat())
        }
        if (letters.isEmpty()) return null
        return SwipeKeyGeometry(
            letters.toCharArray(),
            centersX.toFloatArray(),
            centersY.toFloatArray(),
            widths.toFloatArray()
        )
    }

    /** Буква клавиши: та, что попадает в поле. */
    private fun letterOf(spec: KeySpec): Char? {
        val letter = spec.output.ifEmpty { spec.label }
        if (letter.length != 1) return null
        val char = letter[0]
        return if (char.isLetter()) char.lowercaseChar() else null
    }

    // --- жест -----------------------------------------------------------------

    /** Начало жеста: первая точка пути. */
    fun beginGesture(rawX: Float, rawY: Float) {
        pathCount = 0
        pathLength = 0f
        pathMinX = rawX
        pathMaxX = rawX
        pathMinY = rawY
        pathMaxY = rawY
        crossedCount = 0
        currentLetter = ' '
        refreshGeometry()
        lastSwitchX = rawX
        lastSwitchY = rawY
        appendPoint(rawX, rawY)
        // Первая буква жеста: клавиша, на которую палец встал.
        findNearest(rawX, rawY)
        if (nearestChar != ' ') {
            crossed[crossedCount++] = nearestChar
            currentLetter = nearestChar
        }
    }

    /** Движение пальца: точка пути и клавиши, по которым он прошёл. */
    fun moveGesture(rawX: Float, rawY: Float) {
        appendPoint(rawX, rawY)
        // След рисуется по кадрам: без перерисовки линия не появится.
        service.keyboardRoot?.invalidate()
    }

    /**
     * Конец жеста: решает, свайп это или обычное касание.
     *
     * Короткое касание и прокатка пальца на соседние клавиши остаются
     * обычным вводом буквы: свайпом считается только путь, который прошёл
     * минимум по трём разным буквам и разошёлся по экрану почти на две
     * клавиши.
     */
    fun endGesture(rawX: Float, rawY: Float): SwipeGesture? {
        appendPoint(rawX, rawY)
        val geo = geometry ?: return null
        val keyWidth = geo.averageKeyWidth
        if (keyWidth <= 0f) return null
        val units = pathLength / keyWidth
        if (units <= SwipeConfig.SWIPE_MIN_KEY_UNITS) return null
        val distinct = distinctCrossedCount()
        if (distinct < SwipeConfig.SWIPE_MIN_DISTINCT_LETTERS) return null
        // Сумма микродвижений может обмануть: настоящий свайп ещё и
        // расходится по экрану. Дрожание и прокатка пальца на месте порог
        // размаха не проходят.
        val span = maxOf(pathMaxX - pathMinX, pathMaxY - pathMinY)
        if (span < keyWidth * SwipeConfig.SWIPE_MIN_SPAN_KEY_UNITS) return null
        // Возвратная прокатка (туда-обратно) даёт большой размах, но палец
        // заканчивает рядом с началом. У настоящего свайпа чистое смещение
        // от первой точки к последней близко к размаху.
        val startX = pathX[0]
        val startY = pathY[0]
        val endX = pathX[pathCount - 1]
        val endY = pathY[pathCount - 1]
        val displacement = hypot(endX - startX, endY - startY)
        if (displacement < span * SwipeConfig.SWIPE_MIN_FORWARD_RATIO) return null
        val outX = FloatArray(SwipeConfig.RESAMPLE_POINTS)
        val outY = FloatArray(SwipeConfig.RESAMPLE_POINTS)
        SwipeResampler.resample(pathX, pathY, pathCount, outX, outY, SwipeConfig.RESAMPLE_POINTS)
        val letters = crossed.copyOf(crossedCount)
        val first = letters.firstOrNull() ?: ' '
        val last = letters.lastOrNull() ?: ' '
        Diag.d(
            TAG, "жест принят",
            "keys" to units,
            "span" to span / keyWidth,
            "distinct" to distinct
        )
        return SwipeGesture(
            outX, outY, first, last, crossedCount, pathLength, letters,
            spanPx = span,
            deliberate = span >= keyWidth * SwipeConfig.SWIPE_DELIBERATE_SPAN_KEY_UNITS &&
                distinct >= 4
        )
    }

    /** Сколько разных букв задел палец: повторы при метаниях не считаются. */
    private fun distinctCrossedCount(): Int {
        var count = 0
        for (index in 0 until crossedCount) {
            var seen = false
            for (previous in 0 until index) {
                if (crossed[previous] == crossed[index]) {
                    seen = true
                    break
                }
            }
            if (!seen) count++
        }
        return count
    }

    /** Жест отменён: путь забывается. */
    fun cancelGesture() {
        pathCount = 0
        pathLength = 0f
        pathMinX = 0f
        pathMaxX = 0f
        pathMinY = 0f
        pathMaxY = 0f
        crossedCount = 0
        currentLetter = ' '
    }

    /** Пошёл ли жест за порог свайпа: дальше буква уже не вводится. */
    fun isSwipeSoFar(): Boolean {
        val geo = geometry ?: return false
        val keyWidth = geo.averageKeyWidth
        if (keyWidth <= 0f) return false
        return pathLength / keyWidth > SwipeConfig.SWIPE_ARM_KEY_UNITS
    }

    /** Сколько клавиш прошёл палец. */
    fun crossedCount(): Int = crossedCount

    private fun appendPoint(rawX: Float, rawY: Float) {
        if (pathCount == PATH_CAPACITY) {
            // Путь длиннее буфера: oldest точка вытесняется, длина растёт.
            System.arraycopy(pathX, 1, pathX, 0, PATH_CAPACITY - 1)
            System.arraycopy(pathY, 1, pathY, 0, PATH_CAPACITY - 1)
            pathCount--
            recomputeBounds()
        }
        var previousX = rawX
        var previousY = rawY
        if (pathCount > 0) {
            val last = pathCount - 1
            previousX = pathX[last]
            previousY = pathY[last]
            val dx = rawX - previousX
            val dy = rawY - previousY
            // Дрожание пальца на месте не должно накручивать длину пути:
            // точки ближе пары процентов клавиши просто не пишутся.
            val jitter = (geometry?.averageKeyWidth ?: 0f) * 0.02f
            if (jitter > 0f && hypot(dx, dy) < jitter) return
            pathLength += hypot(dx, dy)
        }
        pathX[pathCount] = rawX
        pathY[pathCount] = rawY
        if (rawX < pathMinX) pathMinX = rawX
        if (rawX > pathMaxX) pathMaxX = rawX
        if (rawY < pathMinY) pathMinY = rawY
        if (rawY > pathMaxY) pathMaxY = rawY
        pathCount++
        walkSegment(previousX, previousY, rawX, rawY)
    }

    /** После вытеснения старых точек размах пересчитывается по буферу. */
    private fun recomputeBounds() {
        if (pathCount <= 0) {
            pathMinX = 0f
            pathMaxX = 0f
            pathMinY = 0f
            pathMaxY = 0f
            return
        }
        var minX = pathX[0]
        var maxX = pathX[0]
        var minY = pathY[0]
        var maxY = pathY[0]
        for (i in 1 until pathCount) {
            if (pathX[i] < minX) minX = pathX[i]
            if (pathX[i] > maxX) maxX = pathX[i]
            if (pathY[i] < minY) minY = pathY[i]
            if (pathY[i] > maxY) maxY = pathY[i]
        }
        pathMinX = minX
        pathMaxX = maxX
        pathMinY = minY
        pathMaxY = maxY
    }

    /**
     * Отрезок пути проходится мелкими шагами: по ним считаются буквы.
     *
     * События движения приходят нечасто, и между ними палец успевает
     * перескочить через клавишу. Шаг в пятую часть клавиши никого не
     * пропускает.
     */
    private fun walkSegment(fromX: Float, fromY: Float, toX: Float, toY: Float) {
        val step = walkStep()
        val dx = toX - fromX
        val dy = toY - fromY
        val length = hypot(dx, dy)
        if (length <= 0f || step <= 0f) {
            updateLetter(toX, toY)
            return
        }
        var travelled = step
        while (travelled < length) {
            val t = travelled / length
            updateLetter(fromX + dx * t, fromY + dy * t)
            travelled += step
        }
        updateLetter(toX, toY)
    }

    /**
     * Буква под пальцем: засчитывается, только когда палец прошёл вперёд.
     *
     * У края клавиши ближайшая буква меняется туда-сюда, и такие метания не
     * должны считаться пройденными буквами. Поэтому новая буква принимается,
     * только если палец отчётливо на ней: расстояние до неё заметно меньше
     * расстояния до прежней.
     */
    private fun updateLetter(rawX: Float, rawY: Float) {
        findNearest(rawX, rawY)
        val nearest = nearestChar
        if (nearest == ' ' || nearest == currentLetter) return
        val margin = switchThreshold()
        if (currentLetter != ' ') {
            val previousDistance = distanceTo(currentLetter, rawX, rawY)
            if (previousDistance - nearestDistance < margin) return
        }
        // Палец должен и пройти вперёд: иначе край клавиши даст лишнюю букву.
        val dx = rawX - lastSwitchX
        val dy = rawY - lastSwitchY
        if (hypot(dx, dy) < margin) return
        currentLetter = nearest
        lastSwitchX = rawX
        lastSwitchY = rawY
        if (crossedCount < CROSSED_CAPACITY) crossed[crossedCount++] = nearest
    }

    /** Шаг, которым проходится отрезок пути. */
    private fun walkStep(): Float {
        val geo = geometry ?: return 0f
        return geo.averageKeyWidth * 0.2f
    }

    /** Насколько палец должен уйти от прежней клавиши, чтобы её сменить. */
    private fun switchThreshold(): Float {
        val geo = geometry ?: return 0f
        return geo.averageKeyWidth * 0.15f
    }

    /** Расстояние от точки до центра клавиши. */
    private fun distanceTo(letter: Char, rawX: Float, rawY: Float): Float {
        val geo = geometry ?: return Float.MAX_VALUE
        val index = geo.indexOf(letter)
        if (index < 0) return Float.MAX_VALUE
        val dx = rawX - geo.centerX[index]
        val dy = rawY - geo.centerY[index]
        return hypot(dx, dy)
    }

    /** Ближайшая к точке буква клавиши и расстояние до неё. */
    private fun findNearest(rawX: Float, rawY: Float) {
        val geo = geometry ?: return
        var best = ' '
        var bestDistance = Float.MAX_VALUE
        for (position in geo.letters.indices) {
            val dx = rawX - geo.centerX[position]
            val dy = rawY - geo.centerY[position]
            val distance = dx * dx + dy * dy
            if (distance < bestDistance) {
                bestDistance = distance
                best = geo.letters[position]
            }
        }
        nearestChar = best
        nearestDistance = kotlin.math.sqrt(bestDistance)
    }

    // --- распознавание --------------------------------------------------------

    /**
     * Распознавание в фоне: результат приходит на главный поток.
     */
    fun recognizeAsync(
        gesture: SwipeGesture,
        language: Language,
        onResult: (List<SwipeCandidate>) -> Unit
    ) {
        try {
            executor.execute {
                val started = SystemClock.uptimeMillis()
                val result = try {
                    recognize(gesture, language)
                } catch (t: Throwable) {
                    Diag.e(TAG, "распознавание свайпа не удалось", t)
                    emptyList()
                }
                Diag.d(TAG, "распознавание свайпа", "ms" to (SystemClock.uptimeMillis() - started))
                service.uiHandler.post {
                    if (service.destroyed) return@post
                    onResult(result)
                }
            }
        } catch (t: RejectedExecutionException) {
            Diag.e(TAG, "распознавание свайпа отклонено", t)
        }
    }

    /**
     * Распознавание жеста: слова словаря, форма которых похожа на жест.
     *
     * Сначала быстрый отбор по первой и последней букве, потом по длине:
     * слово не длиннее пути и не короче его. Дальше для каждого слова
     * строится идеальный путь по центрам клавиш и сравнивается форма.
     *
     * Расчёт ограничен бюджетом: пока он не исчерпан, слова перебираются.
     */
    internal fun recognize(gesture: SwipeGesture, language: Language): List<SwipeCandidate> {
        val lexicon = lexiconFor(language) ?: return emptyList()
        val geo = geometry ?: return emptyList()
        // Быстрый отбор: по первой и последней букве. Если такой пары в
        // словаре нет, берутся все слова на первую букву: палец мог начать
        // не с той клавиши.
        var group = lexicon.group(gesture.firstLetter, gesture.lastLetter)
        if (group.isEmpty()) {
            group = lexicon.startingWith(gesture.firstLetter)
        }
        if (group.isEmpty()) return emptyList()
        val deadline = SystemClock.uptimeMillis() + SwipeConfig.RECOGNITION_BUDGET_MS
        // Короткий жест мог быть прокаткой пальца: слово должно совпасть с
        // его формой заметно лучше, иначе это случайное попадание.
        val shortGesture = gesture.spanPx > 0f &&
            gesture.spanPx < geo.averageKeyWidth * SwipeConfig.SWIPE_SHORT_SPAN_KEY_UNITS
        val limit = SwipeConfig.acceptLimit() *
            if (shortGesture) SwipeConfig.SHORT_ACCEPT_FACTOR else 1f
        // Нижняя граница длины слова: по длине пути видно, сколько букв
        // палец прошёл.
        val span = gesture.lengthPx / geo.averageKeyWidth
        val minLength = maxOf(
            SwipeConfig.MIN_WORD_LENGTH,
            (span / SwipeConfig.MAX_LETTER_SPAN).toInt()
        )
        val results = ArrayList<SwipeCandidate>(SwipeConfig.MAX_CANDIDATES)
        for (index in group) {
            if (SystemClock.uptimeMillis() > deadline) break
            val letters = lexicon.letters(index)
            // Длина слова близка к длине пути: палец идёт от буквы к букве,
            // и задевает клавиши между ними, поэтому пройденных клавиш
            // больше, чем букв в слове.
            if (letters.size > gesture.crossedCount + SwipeConfig.MAX_LENGTH_SLACK) continue
            if (letters.size < minLength) continue
            if (!buildTemplate(letters, geo)) continue
            SwipeResampler.resample(
                templateX, templateY, templateCount,
                resampledX, resampledY, SwipeConfig.RESAMPLE_POINTS
            )
            val distance = compare(gesture, resampledX, resampledY)
            if (distance > limit) continue
            results.add(SwipeCandidate(lexicon.word(index), distance, lexicon.frequency(index)))
        }
        results.sortBy { it.distance }
        return if (results.size > SwipeConfig.MAX_CANDIDATES) {
            results.subList(0, SwipeConfig.MAX_CANDIDATES)
        } else {
            results
        }
    }

    /** Идеальный путь слова: центры клавиш по буквам. */
    private fun buildTemplate(letters: CharArray, geo: SwipeKeyGeometry): Boolean {
        var count = 0
        for (letter in letters) {
            val index = geo.indexOf(letter)
            if (index < 0) return false
            templateX[count] = geo.centerX[index]
            templateY[count] = geo.centerY[index]
            count++
        }
        templateCount = count
        return count >= 2
    }

    /**
     * Сравнение форм: жест приводится к длине и центру идеального пути.
     *
     * Палец может идти по буквам быстрее или медленнее и начать не в самом
     * центре клавиши, поэтому жест масштабируется и сдвигается, а дальше
     * сравнивается уже сама форма.
     */
    private fun compare(gesture: SwipeGesture, tx: FloatArray, ty: FloatArray): Float {
        val templateLength = SwipeResampler.polylineLength(tx, ty, SwipeConfig.RESAMPLE_POINTS)
        if (templateLength <= 0f) return Float.MAX_VALUE
        val gestureLength = SwipeResampler.polylineLength(
            gesture.x, gesture.y, SwipeConfig.RESAMPLE_POINTS
        )
        if (gestureLength <= 0f) return Float.MAX_VALUE
        val scale = (templateLength / gestureLength)
            .coerceIn(SwipeConfig.MIN_SCALE, SwipeConfig.MAX_SCALE)
        var templateCenterX = 0f
        var templateCenterY = 0f
        for (index in 0 until SwipeConfig.RESAMPLE_POINTS) {
            templateCenterX += tx[index]
            templateCenterY += ty[index]
        }
        templateCenterX /= SwipeConfig.RESAMPLE_POINTS
        templateCenterY /= SwipeConfig.RESAMPLE_POINTS
        var gestureCenterX = 0f
        var gestureCenterY = 0f
        for (index in 0 until SwipeConfig.RESAMPLE_POINTS) {
            gestureCenterX += gesture.x[index]
            gestureCenterY += gesture.y[index]
        }
        gestureCenterX /= SwipeConfig.RESAMPLE_POINTS
        gestureCenterY /= SwipeConfig.RESAMPLE_POINTS
        for (index in 0 until SwipeConfig.RESAMPLE_POINTS) {
            normX[index] = (gesture.x[index] - gestureCenterX) * scale + templateCenterX
            normY[index] = (gesture.y[index] - gestureCenterY) * scale + templateCenterY
        }
        val raw = SwipeShape.distance(
            SwipeConfig.METRIC, tx, ty, normX, normY, SwipeConfig.acceptLimit() * templateLength
        )
        return raw / templateLength
    }

    // --- след пальца ----------------------------------------------------------

    /**
     * След пальца: ломаная цветом акцента темы.
     *
     * Рисуется поверх клавиш, пока палец идёт. Путь задан в координатах
     * корня клавиатуры, поэтому линия ложится на буквы, по которым идёт
     * палец.
     */
    fun drawTrail(canvas: Canvas) {
        if (!service.swipeTrailEnabled) return
        if (pathCount < 2) return
        val root = service.keyboardRoot ?: return
        trailPath.reset()
        trailPath.moveTo(pathX[0], pathY[0])
        for (index in 1 until pathCount) {
            trailPath.lineTo(pathX[index], pathY[index])
        }
        val accent = service.keyboardTheme.accentColor
        trailPaint.color = (accent and 0x00FFFFFF) or (TRAIL_ALPHA shl 24)
        trailPaint.strokeWidth = service.dp(4).toFloat()
        // Путь задан в координатах экрана, а холст — в координатах корня
        // клавиатуры: холст сдвигается на положение корня.
        root.getLocationOnScreen(trailLocation)
        val save = canvas.save()
        canvas.translate(-trailLocation[0].toFloat(), -trailLocation[1].toFloat())
        canvas.drawPath(trailPath, trailPaint)
        canvas.restoreToCount(save)
    }

    /** След стёрт: линия исчезает с клавиатуры. */
    fun clearTrail() {
        pathCount = 0
        pathLength = 0f
        service.keyboardRoot?.invalidate()
    }

    /** Остановка фонового потока. */
    fun shutdown() {
        try {
            executor.shutdownNow()
        } catch (_: Throwable) {
        }
    }
}
