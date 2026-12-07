package com.example.emptykeyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Верхняя часть клавиатуры: строка подсказок и капсула не расходятся.
 *
 * Регрессия BK-69: в ландшафте подсказки сжимались до 22 dp, а капсула
 * буфера обмена оставалась 44 dp и снова раздувала строку — окно выходило
 * за бюджет, ряды клавиш оставались низкими.
 */
class KeyboardChromeTest {

    @Test
    fun portraitSuggestionIsFullHeight() {
        assertEquals(44, KeyboardChrome.suggestionHeightDp(landscape = false))
    }

    @Test
    fun landscapeSuggestionIsCompact() {
        assertEquals(22, KeyboardChrome.suggestionHeightDp(landscape = true))
    }

    @Test
    fun capsuleMatchesSuggestionRowInBothOrientations() {
        for (landscape in listOf(false, true)) {
            assertEquals(
                "capsule must not be taller than the suggestion row, landscape=$landscape",
                KeyboardChrome.suggestionHeightDp(landscape),
                KeyboardChrome.capsuleHeightDp(landscape)
            )
        }
    }

    @Test
    fun landscapeChromeIsLowerThanPortrait() {
        assertTrue(
            KeyboardChrome.suggestionHeightDp(landscape = true) <
                KeyboardChrome.suggestionHeightDp(landscape = false)
        )
    }
}
