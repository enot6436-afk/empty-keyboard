package com.example.emptykeyboard

import com.example.emptykeyboard.EmptyKeyboardService.Language
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Свайп-ввод: путь по буквам превращается в слово.
 *
 * На проверке нет телефона, поэтому раскладка задана руками: настоящая
 * геометрия клавиш и настоящий движок свайпа. Проверяется, что жест по
 * буквам слова находится среди кандидатов, что чужой жест не подходит и что
 * конвейер подсказок раскладывает найденные слова по трём слотам.
 */
class SwipeTypeTest {

    /** Раскладка для проверки: три ряда букв, как на клавиатуре. */
    private class Layout {

        companion object {
            private val ROWS = listOf(
                "йцукенгшщзх",
                "фывапролджэ",
                "ячсмитьбю"
            )

            private const val WIDTH = 1100f
            private const val HEIGHT = 300f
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

        /** Геометрия для движка свайпа. */
        fun geometry(): SwipeKeyGeometry {
            val letters = CharArray(centers.size)
            val xs = FloatArray(centers.size)
            val ys = FloatArray(centers.size)
            val widths = FloatArray(centers.size)
            var position = 0
            for (char in centers.keys) {
                letters[position] = char
                xs[position] = centerX(char)
                ys[position] = centerY(char)
                widths[position] = keyWidth(char)
                position++
            }
            return SwipeKeyGeometry(letters, xs, ys, widths)
        }
    }

    /** Жест по буквам слова: путь по центрам клавиш. */
    private fun gestureOf(layout: Layout, word: String): SwipeGesture {
        val rawX = FloatArray(word.length)
        val rawY = FloatArray(word.length)
        for ((index, char) in word.withIndex()) {
            rawX[index] = layout.centerX(char)
            rawY[index] = layout.centerY(char)
        }
        val outX = FloatArray(SwipeConfig.RESAMPLE_POINTS)
        val outY = FloatArray(SwipeConfig.RESAMPLE_POINTS)
        SwipeResampler.resample(
            rawX, rawY, word.length, outX, outY, SwipeConfig.RESAMPLE_POINTS
        )
        val length = SwipeResampler.polylineLength(rawX, rawY, word.length)
        return SwipeGesture(
            outX, outY, word[0], word[word.length - 1], word.length, length,
            CharArray(word.length) { word[it] }
        )
    }

    /** Словарь свайпа из рук: слова разложены по краям. */
    private fun lexiconOf(vararg words: String): List<DictionaryText> =
        words.mapIndexed { index, word -> DictionaryText(index, word, 1000 - index) }

    private fun engine(
        layout: Layout,
        words: List<DictionaryText>
    ): SwipeEngine {
        val service = EmptyKeyboardService()
        val engine = SwipeEngine(service)
        engine.setGeometry(layout.geometry())
        engine.setLexicon(words, Language.RU)
        return engine
    }

    /** Точки пути на равных расстояниях: длина делится на части. */
    @Test
    fun путь_ресэмплируется_равномерно() {
        val xs = floatArrayOf(0f, 10f)
        val ys = floatArrayOf(0f, 0f)
        val outX = FloatArray(4)
        val outY = FloatArray(4)
        SwipeResampler.resample(xs, ys, 2, outX, outY, 4)
        assertEquals(0f, outX[0], 0.001f)
        assertEquals(3.33f, outX[1], 0.01f)
        assertEquals(6.67f, outX[2], 0.01f)
        assertEquals(10f, outX[3], 0.001f)
    }

    /** Один и тот же путь: расстояние нулевое. */
    @Test
    fun одинаковые_пути_совпадают() {
        val xs = floatArrayOf(0f, 5f, 10f)
        val ys = floatArrayOf(0f, 5f, 0f)
        val distance = SwipeShape.frechet(xs, ys, xs, ys, 100f)
        assertEquals(0f, distance, 0.001f)
    }

    /** Сдвинутый путь: расстояние равно сдвигу. */
    @Test
    fun сдвинутый_путь_измеряется_сдвигом() {
        val xs = floatArrayOf(0f, 5f, 10f)
        val ys = floatArrayOf(0f, 5f, 0f)
        val shifted = floatArrayOf(0f, 5f, 10f)
        val shiftedY = floatArrayOf(3f, 8f, 3f)
        val distance = SwipeShape.frechet(xs, ys, shifted, shiftedY, 100f)
        assertEquals(3f, distance, 0.01f)
    }

    /** DTW считает среднюю цену шага: сдвиг виден, но не раздут. */
    @Test
    fun dtw_измеряет_сдвиг_пути() {
        val xs = floatArrayOf(0f, 5f, 10f)
        val ys = floatArrayOf(0f, 5f, 0f)
        val shiftedY = floatArrayOf(3f, 8f, 3f)
        val distance = SwipeShape.dtw(xs, ys, xs, shiftedY, 100f)
        assertTrue("расстояние должно быть больше нуля: $distance", distance > 0f)
        assertTrue("расстояние не должно быть больше сдвига: $distance", distance <= 3.01f)
    }

    /** Лексикон раскладывает слова по первой и последней букве. */
    @Test
    fun лексикон_группирует_слова_по_краям() {
        val lexicon = SwipeLexicon()
        lexicon.build(
            lexiconOf("привет", "парк", "тест", "прыг"),
            { char -> char in 'а'..'я' || char == 'ё' }
        )
        assertEquals(4, lexicon.size)
        val group = lexicon.group('п', 'т')
        assertEquals(1, group.size)
        assertEquals("привет", lexicon.word(group[0]))
        assertEquals(1, lexicon.group('п', 'к').size)
        assertEquals(1, lexicon.group('п', 'г').size)
        assertEquals(0, lexicon.group('п', 'р').size)
        assertEquals(0, lexicon.group('я', 'т').size)
    }

    /** Жест по буквам слова находит это слово первым. */
    @Test
    fun жест_по_буквам_находит_слово() {
        val layout = Layout()
        val engine = engine(layout, lexiconOf("привет", "парк", "тест", "природа"))
        val candidates = engine.recognize(gestureOf(layout, "привет"), Language.RU)
        assertTrue("кандидатов нет", candidates.isNotEmpty())
        assertEquals("привет", candidates.first().word)
        assertEquals(0f, candidates.first().distance, 0.02f)
    }

    /**
     * Жест считает пройденные клавиши: по пути между событиями палец
     * перескакивает через клавиши, и они тоже считаются.
     */
    @Test
    fun жест_считает_пройденные_буквы() {
        val layout = Layout()
        val engine = engine(layout, lexiconOf("привет"))
        engine.beginGesture(layout.centerX('п'), layout.centerY('п'))
        for (char in "ривет") {
            engine.moveGesture(layout.centerX(char), layout.centerY(char))
        }
        val gesture = engine.endGesture(layout.centerX('т'), layout.centerY('т'))
        assertNotNull(gesture)
        val swipe = gesture!!
        assertEquals('п', swipe.firstLetter)
        assertEquals('т', swipe.lastLetter)
        assertTrue(
            "пройденных клавиш должно быть не меньше букв в слове: ${swipe.crossedCount}",
            swipe.crossedCount >= 6
        )
        assertTrue(
            "пройденных клавиш не должно быть слишком много: ${swipe.crossedCount}",
            swipe.crossedCount <= 12
        )
    }

    /** Короткое касание свайпом не считается: буква вводится обычным вводом. */
    @Test
    fun короткое_касание_не_свайп() {
        val layout = Layout()
        val engine = engine(layout, lexiconOf("привет"))
        engine.beginGesture(layout.centerX('п'), layout.centerY('п'))
        engine.moveGesture(layout.centerX('п') + 2f, layout.centerY('п'))
        val gesture = engine.endGesture(layout.centerX('п') + 2f, layout.centerY('п'))
        assertEquals(null, gesture)
    }

    /**
     * Прокатка пальца по двум клавишам не свайп: при быстрой печати палец
     * часто съезжает на соседнюю букву, и это не должно вставлять слово.
     */
    @Test
    fun прокатка_по_двум_клавишам_не_свайп() {
        val layout = Layout()
        val engine = engine(layout, lexiconOf("фыва"))
        engine.beginGesture(layout.centerX('ф'), layout.centerY('ф'))
        engine.moveGesture(layout.centerX('ы'), layout.centerY('ы'))
        engine.moveGesture(layout.centerX('ы') + layout.keyWidth('ы') * 0.4f, layout.centerY('ы'))
        val gesture = engine.endGesture(layout.centerX('ы') + layout.keyWidth('ы') * 0.4f, layout.centerY('ы'))
        assertEquals("прокатка по двум клавишам не должна быть свайпом", null, gesture)
    }

    /**
     * Даже длинный путь по двум буквам не свайп: настоящий жест проходит
     * минимум по трём разным клавишам.
     */
    @Test
    fun путь_по_двум_буквам_не_свайп() {
        val layout = Layout()
        val engine = engine(layout, lexiconOf("йф"))
        engine.beginGesture(layout.centerX('й'), layout.centerY('й'))
        engine.moveGesture(layout.centerX('ф'), layout.centerY('ф'))
        val gesture = engine.endGesture(layout.centerX('ф'), layout.centerY('ф'))
        assertEquals("две буквы — ещё не свайп", null, gesture)
    }

    /**
     * Возвратная прокатка по трём клавишам не свайп: палец съехал на две
     * соседние буквы и вернулся. Размах и число букв проходят старые пороги,
     * но смещение от начала к концу почти нулевое.
     */
    @Test
    fun возвратная_прокатка_по_трём_клавишам_не_свайп() {
        val layout = Layout()
        val engine = engine(layout, lexiconOf("йцу"))
        engine.beginGesture(layout.centerX('й'), layout.centerY('й'))
        engine.moveGesture(layout.centerX('ц'), layout.centerY('ц'))
        engine.moveGesture(layout.centerX('у'), layout.centerY('у'))
        val gesture = engine.endGesture(layout.centerX('й'), layout.centerY('й'))
        assertEquals("возврат в начало — не свайп", null, gesture)
    }

    /**
     * Возврат со смещением на соседнюю клавишу тоже не свайп: палец почти
     * вернулся, чистое смещение мало по сравнению с размахом.
     */
    @Test
    fun возврат_со_смещением_на_соседнюю_клавишу_не_свайп() {
        val layout = Layout()
        val engine = engine(layout, lexiconOf("йцу"))
        engine.beginGesture(layout.centerX('й'), layout.centerY('й'))
        engine.moveGesture(layout.centerX('ц'), layout.centerY('ц'))
        engine.moveGesture(layout.centerX('у'), layout.centerY('у'))
        val gesture = engine.endGesture(layout.centerX('ц'), layout.centerY('ц'))
        assertEquals("почти полный возврат — не свайп", null, gesture)
    }

    /**
     * Прямой короткий жест по трём буквам остаётся свайпом: палец прошёл
     * вперёд, смещение близко к размаху, поэтому проверка направленности
     * его не отсекает.
     */
    @Test
    fun прямой_короткий_жест_по_трём_буквам_остаётся_свайпом() {
        val layout = Layout()
        val engine = engine(layout, lexiconOf("йцу", "привет"))
        engine.beginGesture(layout.centerX('й'), layout.centerY('й'))
        engine.moveGesture(layout.centerX('ц'), layout.centerY('ц'))
        engine.moveGesture(layout.centerX('у'), layout.centerY('у'))
        // Конец чуть правее центра «у», чтобы длина пути прошла порог
        // SWIPE_MIN_KEY_UNITS (2.2 клавиши) при тех же трёх разных буквах.
        val endX = layout.centerX('у') + layout.keyWidth('у') * 0.4f
        val gesture = engine.endGesture(endX, layout.centerY('у'))
        assertNotNull("прямой жест по трём буквам должен быть свайпом", gesture)
        val swipe = gesture!!
        assertEquals('й', swipe.firstLetter)
        assertEquals('у', swipe.lastLetter)
        assertTrue("разных букв должно быть >= 3", swipe.crossedCount >= 3)
    }

    /** Чужой жест не подходит: слово найдено не должно. */
    @Test
    fun чужой_жест_не_подходит() {
        val layout = Layout()
        val engine = engine(layout, lexiconOf("привет", "парк", "тест"))
        val candidates = engine.recognize(gestureOf(layout, "парк"), Language.RU)
        assertTrue("кандидатов нет", candidates.isNotEmpty())
        assertEquals("парк", candidates.first().word)
        assertTrue(
            "чужое слово не должно было попасть в кандидаты: $candidates",
            candidates.none { it.word == "тест" }
        )
    }

    /** Слова не той раскладки в лексикон не попадают: у них нет клавиши. */
    @Test
    fun чужая_раскладка_в_лексикон_не_попадает() {
        val layout = Layout()
        val engine = engine(layout, lexiconOf("привет", "hello"))
        val candidates = engine.recognize(gestureOf(layout, "привет"), Language.RU)
        assertTrue("кандидатов нет", candidates.isNotEmpty())
        assertEquals("привет", candidates.first().word)
    }

    /**
     * Настоящий словарь: слово находится среди кандидатов, а расчёт
     * укладывается в бюджет.
     */
    @Test
    fun свайп_находит_слово_в_настоящем_словаре() {
        val keyboard = TestKeyboard(Language.RU)
        keyboard.openDictionary()
        val layout = Layout()
        val engine = SwipeEngine(keyboard.service)
        engine.setGeometry(layout.geometry())
        engine.buildLexicon(keyboard.engine.dictionaryFor(Language.RU), Language.RU)
        val gesture = gestureOf(layout, "привет")
        val started = System.currentTimeMillis()
        val candidates = engine.recognize(gesture, Language.RU)
        val elapsed = System.currentTimeMillis() - started
        assertTrue("кандидатов нет", candidates.isNotEmpty())
        assertEquals("привет", candidates.first().word)
        assertTrue(
            "распознавание не уложилось в бюджет: $elapsed мс",
            elapsed <= SwipeConfig.RECOGNITION_BUDGET_MS
        )
    }

    /** Конвейер раскладывает слова свайпа по трём слотам. */
    @Test
    fun конвейер_кладёт_слова_свайпа_в_слоты() {        val keyboard = TestKeyboard(Language.RU)
        keyboard.openDictionary()
        val engine = keyboard.engine
        val request = PipelineRequest(
            before = "",
            context = emptyList(),
            prefix = "",
            typed = "",
            language = Language.RU,
            inputContext = InputContext.EMPTY,
            swipe = listOf(
                SwipeCandidate("привет", 0.10f, 1000),
                SwipeCandidate("пример", 0.20f, 500),
                SwipeCandidate("природа", 0.30f, 300),
                SwipeCandidate("призыв", 0.40f, 100)
            )
        )
        val result = engine.pipeline.compute(
            request,
            System.currentTimeMillis() + SuggestionConfig.TOTAL_BUDGET_MS
        )
        assertNotNull(result.slots.getOrNull(1))
        assertEquals("привет", result.slots[1].word)
        assertEquals(3, result.slots.size)
        assertTrue(
            "в слотах должны быть только слова свайпа: ${result.slots.map { it.word }}",
            result.slots.all { slot ->
                slot.word.isEmpty() || slot.word in listOf("привет", "пример", "природа", "призыв")
            }
        )
    }
}
