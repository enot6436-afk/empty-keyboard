package com.example.emptykeyboard

import com.example.emptykeyboard.EmptyKeyboardService.Language
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Исправление по попаданиям: слово, которое лучше объясняет касания, чем
 * набранное.
 *
 * Клавиатура в проверке настоящая по раскладке (ЙЦУКЕН) и по словарю, но
 * геометрия ключей задана руками: без телефона настоящих касаний не будет.
 *
 * Разбираются три случая:
 *  * палец привычно попадает в одно и то же место клавиши — модель это видит;
 *  * пользователь не попал по клавише и буквы не хватает — слово дописывается;
 *  * слово, которое пользователь вводит сам, не исправляется никогда.
 */
class TouchCorrectionTest {

    private lateinit var keyboard: TestKeyboard
    private lateinit var layout: TestLayout

    @Before
    fun setUp() {
        keyboard = TestKeyboard(Language.RU)
        keyboard.openDictionary()
        keyboard.buildTries()
        layout = TestLayout()
        val model = keyboard.service.touchModel
        for (char in layout.letters) {
            model.updateGeometry(
                char,
                layout.centerX(char),
                layout.centerY(char),
                layout.keyWidth(char),
                layout.keyHeight(char)
            )
        }
    }

    /** Выученное на проверке не остаётся на диске. */
    @After
    fun tearDown() {
        keyboard.clearUserModel()
    }

    /** Модель видит привычное место попадания: смещение пальца запоминается. */
    @Test
    fun модельЗапоминаетМестоПопадания() {
        val model = keyboard.service.touchModel
        repeat(8) { type("молоко") }
        assertTrue(
            "модель не накопила попаданий: ${model.hitsFor('м')}",
            model.hitsFor('м') >= 8
        )
        // Палец привычно приходит правее и ниже центра: значит и «м» он целит
        // правее и ниже, и издержки на соседнюю клавишу считаются честно.
        val own = model.touchCost('м', model.matchWord("молоко"))
        val neighbour = model.touchCost('н', model.matchWord("молоко"))
        val far = model.touchCost('ы', model.matchWord("молоко"))
        assertTrue(
            "своя буква не дешевле соседней: $own $neighbour $far",
            own < neighbour && neighbour < far
        )
    }

    /**
     * Пропущенная клавиша: пользователь хотел «здравствуйте», но не попал по
     * «в» — слово дописывается.
     */
    @Test
    fun дописываетПропущеннуюБукву() {
        type("здрастуйте")
        val correction = keyboard.engine.searchTouchCorrection(
            "здрастуйте", Language.RU, InputContextType.OTHER, emptyList()
        )
        assertNotNull("исправление не найдено", correction)
        assertTrue(
            "исправлено на «${correction?.word}»",
            correction?.word == "здравствуйте"
        )
    }

    /**
     * Пропущенная клавиша видна в строке подсказок и исправляется пробелом.
     */
    @Test
    fun пропущеннаяБукваПопадаетВПодсказки() {
        type("здрастуйте")
        val engine = keyboard.engine
        engine.cachedTouchCorrection = engine.searchTouchCorrection(
            "здрастуйте", Language.RU, InputContextType.OTHER, emptyList()
        )
        val slots = keyboard.slots("здрастуйте")
        assertTrue(
            "«здравствуйте» нет в подсказках: $slots",
            slots.contains("здравствуйте")
        )
        val decision = keyboard.autocorrect("здрастуйте")
        assertNotNull("автопоправки нет", decision)
        assertTrue(
            "пробел поставит «${decision?.word}»",
            decision?.word == "здравствуйте"
        )
    }

    /**
     * Попадание в соседнюю клавишу: палец сдвинулся, и буква в слове стала
     * другой — слово всё равно узнаётся.
     */
    @Test
    fun узнаётСловоПоСоседнейКлавише() {
        // Палец привычно приходит правее: буквы он нажимает верно, но модель
        // уже знает, куда он целился.
        repeat(6) { type("привет", offsetX = 0.35f, offsetY = 0.2f) }
        val model = keyboard.service.touchModel
        val start = model.matchWord("привет")
        assertTrue("слово не в буфере попаданий", start >= 0)
        val own = model.touchCost('р', start + 1)
        val neighbour = model.touchCost('о', start + 1)
        assertTrue(
            "своя буква не дешевле соседней: $own $neighbour",
            own < neighbour
        )
    }

    /** Слова пользователя не исправляются: свои слова не трогаем. */
    @Test
    fun своиСловаНеИсправляются() {
        val word = "здрастуйте"
        type(word)
        val engine = keyboard.engine
        val model = engine.userModelFor(Language.RU)
        // Пользователь вводил это слово несколько раз: теперь оно его.
        repeat(5) {
            model.train(listOf(word), 0, InputContextType.OTHER) { false }
        }
        assertTrue(
            "модель не считает слово своим",
            model.isUserWord(word, InputContextType.OTHER)
        )
        assertNull(
            "слово пользователя исправлено",
            engine.searchTouchCorrection(
                word, Language.RU, InputContextType.OTHER, emptyList()
            )
        )
        assertTrue(
            "для слова пользователя найдены правки",
            engine.findCorrections(word, Language.RU, InputContextType.OTHER).isEmpty()
        )
    }

    /** Поиск укладывается в бюджет: он идёт после каждой буквы. */
    @Test
    fun поискУкладываетсяВБюджет() {
        type("здрастуйте")
        val engine = keyboard.engine
        // Прогрев: страницы словаря и бора входят в память.
        repeat(3) {
            engine.searchTouchCorrection(
                "здрастуйте", Language.RU, InputContextType.OTHER, emptyList()
            )
        }
        var worst = 0L
        var total = 0L
        val iterations = 10
        for (index in 0 until iterations) {
            val started = System.nanoTime()
            engine.searchTouchCorrection(
                "здрастуйте", Language.RU, InputContextType.OTHER, emptyList()
            )
            val elapsed = System.nanoTime() - started
            total += elapsed
            if (elapsed > worst) worst = elapsed
        }
        val average = total / iterations / 1_000_000.0
        val budget = SuggestionConfig.TOUCH_BUDGET_MS.toDouble()
        println("поиск по попаданиям: среднее $average мс, худший ${worst / 1_000_000.0} мс")
        assertTrue(
            "поиск по попаданиям: среднее $average мс, худший ${worst / 1_000_000.0} мс",
            average <= budget
        )
    }

    /**
     * Набрать слово: каждое нажатие записывается в модель касаний.
     *
     * Смещение [offsetX] и [offsetY] задают, куда именно пришёлся палец
     * относительно центра клавиши.
     */
    private fun type(word: String, offsetX: Float = 0f, offsetY: Float = 0f) {
        val model = keyboard.service.touchModel
        for (char in word) {
            val centerX = layout.centerX(char)
            val centerY = layout.centerY(char)
            val width = layout.keyWidth(char)
            val height = layout.keyHeight(char)
            model.record(
                char, centerX, centerY, width, height,
                centerX + offsetX * width, centerY + offsetY * height
            )
        }
    }
}

/**
 * Геометрия клавиатуры для проверки: раскладка ЙЦУКЕН, три ряда.
 *
 * Ряды разной длины, поэтому клавиши в них разной ширины — как на настоящей
 * клавиатуре.
 */
private class TestLayout {

    companion object {
        private val ROWS = listOf(
            "йцукенгшщзх",
            "фывапролджэ",
            "ячсмитьбю"
        )

        private const val WIDTH = 1100f
        private const val HEIGHT = 120f
    }

    private val centers = HashMap<Char, FloatArray>()

    val letters: List<Char>
        get() = centers.keys.toList()

    init {
        for ((rowIndex, row) in ROWS.withIndex()) {
            val keyWidth = WIDTH / row.length
            for ((index, char) in row.withIndex()) {
                centers[char] = floatArrayOf(
                    keyWidth * (index + 0.5f),
                    HEIGHT * (rowIndex + 0.5f),
                    keyWidth,
                    HEIGHT
                )
            }
        }
    }

    fun centerX(char: Char): Float = centers[char]!![0]

    fun centerY(char: Char): Float = centers[char]!![1]

    fun keyWidth(char: Char): Float = centers[char]!![2]

    fun keyHeight(char: Char): Float = centers[char]!![3]
}
