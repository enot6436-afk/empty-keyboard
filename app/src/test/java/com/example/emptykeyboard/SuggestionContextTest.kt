package com.example.emptykeyboard

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * Словарь и контекст: проверка на настоящих файлах из assets.
 *
 * Тест открывает те же бинарники, что и приложение, и проверяет то, что
 * обещано в ARCHITECTURE.md:
 *
 *  * после «как у тебя» подсказывается «дела», после «спасибо за» — «помощь»;
 *  * при префиксе слово дописывается, а не заменяется;
 *  * запрос укладывается в 5 мс;
 *  * «ё» восстанавливается по контексту и не навязывается.
 *
 * Файлы читаются через mmap, как в приложении: в куче словарь целиком не
 * лежит.
 */
class SuggestionContextTest {

    private lateinit var dictionary: WordDictionary
    private lateinit var ngrams: SuggestionEngine.NgramStore

    @Before
    fun setUp() {
        val assets = lmDir()
        dictionary = WordDictionary()
        assertTrue(
            "словарь не открылся",
            dictionary.openFile(File(assets, WordDictionary.ASSET_RU))
        )
        ngrams = SuggestionEngine.NgramStore()
        assertTrue(
            "n-граммы не открылись",
            ngrams.openFile(File(assets, SuggestionEngine.NgramStore.ASSET_RU), dictionary)
        )
    }

    @After
    fun tearDown() {
        ngrams.close()
        dictionary.close()
    }

    /** Каталог с бинарниками: тест запускается из корня модуля. */
    private fun lmDir(): File {
        val candidates = listOf(
            File("lm"),
            File("../lm"),
            File("app/lm"),
            File("src/main/assets"),
            File("app/src/main/assets"),
            File("../app/src/main/assets")
        )
        for (candidate in candidates) {
            if (File(candidate, WordDictionary.ASSET_RU).exists()) return candidate
        }
        throw AssertionError("не найден каталог с бинарниками словаря")
    }

    /** Пул продолжений контекста: те же слова, что видит приложение. */
    private fun pool(context: List<String>): NgramPool {
        val ids = context.map { dictionary.exactIndex(it) }
        return ngrams.continuations(
            ids.getOrNull(ids.size - 3) ?: -1,
            ids.getOrNull(ids.size - 2) ?: -1,
            ids.lastOrNull() ?: -1
        )
    }

    /** Слова пула в порядке убывания оценки. */
    private fun words(pool: NgramPool): List<String> =
        pool.entries.map { dictionary.wordAt(it.index) ?: "" }

    @Test
    fun dictionaryIsBigEnough() {
        assertTrue(
            "слов в словаре: ${dictionary.wordCount}",
            dictionary.wordCount >= 300_000
        )
    }

    @Test
    fun afterКакУТебяСледуетДела() {
        val words = words(pool(listOf("как", "у", "тебя")))
        assertTrue("после «как у тебя» нет «дела»: $words", words.contains("дела"))
        assertEquals("дела", words.first())
    }

    @Test
    fun триСлотаЛучшийВЦентре() {
        // Как раскладывает конвейер: слева, в центре и справа.
        val slots = slots(listOf("как", "у", "тебя"))
        assertEquals(3, slots.size)
        assertEquals("дела", slots[1])
        assertTrue("слева и справа пустые: $slots", slots[0].isNotEmpty() && slots[2].isNotEmpty())

        val other = slots(listOf("спасибо", "за"))
        assertEquals("помощь", other[1])
    }

    /**
     * Слоты строки подсказок: в центре лучший вариант.
     *
     * Так же, как раскладывает конвейер: из кандидатов, отсортированных по
     * оценке, лучший идёт в центр.
     */
    private fun slots(context: List<String>): List<String> {
        val ranked = pool(context).entries.sortedByDescending { it.score }
        fun word(position: Int): String =
            ranked.getOrNull(position)?.let { dictionary.wordAt(it.index) } ?: ""
        return listOf(word(1), word(0), word(2))
    }

    @Test
    fun послеСпасибоЗаСледуетПомощь() {
        val words = words(pool(listOf("спасибо", "за")))
        assertTrue("после «спасибо за» нет «помощь»: $words", words.contains("помощь"))
        assertEquals("помощь", words.first())
    }

    @Test
    fun afterПробелСледующееСловоПоДвумПоследним() {
        // Контекст из двух слов: триграммы по двум последним.
        val pool = pool(listOf("спасибо", "за"))
        assertEquals("уровень триграмм", 3, pool.level)
        // Контекст из трёх слов: квадриграммы по трём последним.
        val long = pool(listOf("как", "у", "тебя"))
        assertEquals("уровень квадриграмм", 4, long.level)
    }

    @Test
    fun приПрефиксеСловоДописывается() {
        // Слова пула, подходящие под префикс: «дела» остаётся первой.
        val pool = pool(listOf("как", "у", "тебя"))
        val matching = words(pool).filter { it.startsWith("д") }
        assertTrue("после «как у тебя» + «д» нет «дела»: $matching", matching.contains("дела"))
        assertEquals("дела", matching.first())

        // Слова словаря по префиксу дописываются: «дела» среди лучших.
        val range = dictionary.rangeForPrefix("дела")
        val top = dictionary.topByFrequency(range[0], range[1], 3)
        val topWords = top.map { dictionary.wordAt(it.index) ?: "" }
        assertTrue("в словаре нет «дела»: $topWords", topWords.contains("дела"))
    }

    @Test
    fun запросУкладываетсяВ5Мс() {
        val contexts = listOf(
            listOf("как", "у", "тебя"),
            listOf("спасибо", "за"),
            listOf("я", "не", "могу"),
            listOf("ты", "знаешь", "что"),
            listOf("мне", "нужно", "с"),
            listOf("это", "было", "в"),
            listOf("он", "сказал", "что"),
            listOf("мы", "должны", "быть")
        )
        // Прогрев: страницы файла входят в память.
        repeat(50) { query(contexts[it % contexts.size], "д") }

        var worst = 0L
        var total = 0L
        val iterations = 200
        for (index in 0 until iterations) {
            val started = System.nanoTime()
            query(contexts[index % contexts.size], "д")
            val elapsed = System.nanoTime() - started
            total += elapsed
            if (elapsed > worst) worst = elapsed
        }
        val average = total / iterations / 1_000_000.0
        println("запрос подсказок: среднее $average мс, худший ${worst / 1_000_000.0} мс")
        assertTrue("запрос в среднем $average мс, худший ${worst / 1_000_000.0} мс", average <= 5.0)
    }

    /**
     * Один запрос подсказок: как в конвейере — продолжения контекста,
     * слова по префиксу и поиск исправления на расстоянии 1.
     */
    private fun query(context: List<String>, prefix: String) {
        val pool = pool(context)
        for (entry in pool.entries) {
            dictionary.wordAt(entry.index)
            dictionary.frequencyAt(entry.index)
        }
        val range = dictionary.rangeForPrefix(prefix)
        val top = dictionary.topByFrequency(range[0], range[1], 12)
        for (entry in top) {
            dictionary.wordAt(entry.index)
        }
        // Поиск правок на расстоянии 1 — самая частая работа при вводе.
        for (variant in editVariants(prefix)) {
            dictionary.exactIndex(variant)
        }
    }

    /** Варианты слова с одной правкой: как в движке. */
    private fun editVariants(word: String): List<String> {
        val alphabet = "абвгдеёжзийклмнопрстуфхцчшщъыьэюя"
        val result = ArrayList<String>(word.length * (alphabet.length + 2) + word.length)
        for (index in word.indices) {
            result.add(word.removeRange(index, index + 1))
        }
        for (index in 0 until word.length - 1) {
            if (word[index] != word[index + 1]) {
                result.add(
                    word.substring(0, index) + word[index + 1] + word[index] +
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
        return result
    }

    @Test
    fun находитОпечатки() {
        val found = corrections("привт")
        val words = found.map { it.word }
        assertTrue("«привет» не найдено: $words", words.contains("привет"))
        assertEquals(1, found.first { it.word == "привет" }.distance)
    }

    @Test
    fun дописываетСловоПоСловарю() {
        // По префиксу «прив» дописывается «привет».
        val range = dictionary.rangeForPrefix("прив")
        val top = dictionary.topByFrequency(range[0], range[1], 3)
        val words = top.map { dictionary.wordAt(it.index) ?: "" }
        assertTrue("«привет» не найдено: $words", words.contains("привет"))
    }

    @Test
    fun поискОпечатокУкладываетсяВБюджет() {
        val typed = "превед"
        // Прогрев.
        repeat(20) { corrections(typed) }
        var worst = 0L
        var total = 0L
        val iterations = 100
        for (index in 0 until iterations) {
            val started = System.nanoTime()
            corrections(typed)
            val elapsed = System.nanoTime() - started
            total += elapsed
            if (elapsed > worst) worst = elapsed
        }
        val average = total / iterations / 1_000_000.0
        println("поиск опечаток: среднее $average мс, худший ${worst / 1_000_000.0} мс")
        assertTrue(
            "поиск опечаток: среднее $average мс, худший ${worst / 1_000_000.0} мс",
            average <= 5.0
        )
    }

    /** Правки опечаток по словарю — тот же код, что в движке. */
    private fun corrections(typed: String): List<DictionaryCorrection> =
        dictionaryCorrections(
            dictionary,
            typed,
            "абвгдеёжзийклмнопрстуфхцчшщъыьэюя",
            2,
            System.nanoTime() + 3_000_000L,
            160,
            12
        )

    @Test
    fun восстанавливаетЁКогдаКорпусГоворитОднозначно() {
        // После «ещё не» корпус пишет «всё» в семь раз чаще, чем «все».
        val restoration = restoreYoWord("все", dictionary, pool(listOf("ещё", "не")))
        assertNotNull("после «ещё не» должно быть «всё»", restoration)
        assertEquals("всё", restoration!!.word)
    }

    @Test
    fun неМеняетЁБезОднозначногоКонтекста() {
        // После «с тобой» корпус чаще пишет «все» — менять нельзя.
        assertNull(
            "«все» не должно превращаться в «всё»",
            restoreYoWord("все", dictionary, pool(listOf("с", "тобой")))
        )
        // Без контекста слова нет в корпусе — восстанавливать нечего.
        assertNull(
            "без контекста «ё» не восстанавливается",
            restoreYoWord("все", dictionary, NgramPool(0, emptyList()))
        )
    }

    @Test
    fun неПридумываетВариантыСЁ() {
        // У «перемена» нет варианта с «ё» в словаре — слово не трогаем.
        assertNull(
            "у «перемена» нет варианта с «ё»",
            restoreYoWord("перемена", dictionary, pool(listOf("как", "у", "тебя")))
        )
        val variants = yoVariantsOf("перемена", dictionary)
        assertTrue("найдены выдуманные варианты: $variants", variants.isEmpty())
    }

    @Test
    fun находитСловаСловаря() {
        assertTrue(dictionary.exactIndex("дела") >= 0)
        assertTrue(dictionary.exactIndex("помощь") >= 0)
        assertTrue(dictionary.exactIndex("всё") >= 0)
        assertTrue(dictionary.exactIndex("перемена") >= 0)
        assertEquals(-1, dictionary.exactIndex("переменна"))
    }

    @Test
    fun неЦензурныеСловаПомечены() {
        val index = dictionary.exactIndex("бля")
        if (index >= 0) {
            assertTrue("слово «бля» должно быть помечено", dictionary.isProfane(index))
        }
    }
}
