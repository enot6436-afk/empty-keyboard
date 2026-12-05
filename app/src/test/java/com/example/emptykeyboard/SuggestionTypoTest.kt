package com.example.emptykeyboard

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Правки опечаток: верный вариант должен попасть в строку подсказок.
 *
 * Проверка идёт по настоящему словарю из assets и по тому же конвейеру, что и
 * в приложении: кандидаты собираются, оцениваются одной логлинейной смесью и
 * раскладываются по трём слотам.
 *
 * Разбираются частые опечатки: перепутанные буквы, пропущенная буква,
 * напечатанное дважды. Часть из них есть в словаре (корпус субтитров
 * включает и ошибки), поэтому слово «настоящее» проверяется по частоте, а не
 * по одному только наличию в словаре.
 */
class SuggestionTypoTest {

    private lateinit var keyboard: TestKeyboard

    @Before
    fun setUp() {
        keyboard = TestKeyboard()
        keyboard.openDictionary()
    }

    /**
     * Главная проверка: у каждой опечатки в строке подсказок есть верный
     * вариант.
     *
     * «Чтото» — это «что»: слова «что-то» в словаре нет, в нём нет и слов с
     * дефисом вообще, поэтому ближайшее настоящее слово — «что».
     */
    @Test
    fun опечаткиДаютВерныйВариант() {
        val cases = listOf(
            "првив" to "привет",
            "првиет" to "привет",
            "спсаибо" to "спасибо",
            "здраствуйте" to "здравствуйте",
            "чтото" to "что",
            "пожалуста" to "пожалуйста"
        )
        for ((typed, expected) in cases) {
            val slots = keyboard.slots(typed)
            assertTrue(
                "«$typed»: в верном варианте нет «$expected»: $slots",
                slots.contains(expected)
            )
        }
    }

    /** Опечатка исправляется пробелом: верный вариант ставится вместо слова. */
    @Test
    fun опечаткиИсправляютсяПробелом() {
        val cases = listOf(
            "првив" to "привет",
            "првиет" to "привет",
            "спсаибо" to "спасибо",
            "здраствуйте" to "здравствуйте",
            "пожалуста" to "пожалуйста"
        )
        for ((typed, expected) in cases) {
            val decision = keyboard.autocorrect(typed)
            assertNotNull("«$typed»: автопоправки нет", decision)
            assertTrue(
                "«$typed»: пробел поставит «${decision?.word}», а не «$expected»",
                decision?.word == expected
            )
        }
    }

    /** Настоящее слово словаря не трогается: «код» — это «код». */
    @Test
    fun обычныеСловаНеИсправляются() {
        val decision = keyboard.autocorrect("код")
        assertTrue("«код» исправлен на «${decision?.word}»", decision == null)
    }

    /** Лишняя буква в конце слова — тоже опечатка: «приветт» это «привет». */
    @Test
    fun лишняяБукваИсправляется() {
        val slots = keyboard.slots("приветт")
        assertTrue("«приветт» не исправлено: $slots", slots.contains("привет"))
    }
}
