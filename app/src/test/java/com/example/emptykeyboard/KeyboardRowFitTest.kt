package com.example.emptykeyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * Подгонка рядов клавиш под бюджет экрана (BK-65).
 *
 * Проверяется чистая арифметика: в портрете высокие ряды не трогаются, а в
 * ландшафте сумма уменьшается до бюджета, но не ниже минимальной высоты.
 */
class KeyboardRowFitTest {

    private val minRow = 60

    @Test
    fun keepsHeightsWhenTheyFitBudget() {
        val heights = listOf(144, 144, 144, 144, 144)

        val fitted = KeyboardRowFit.fit(heights, budgetPx = 1036, minRowHeightPx = minRow)

        assertSame(heights, fitted)
    }

    @Test
    fun shrinksRowsToBudget() {
        val heights = listOf(144, 144, 144, 144, 144)

        val fitted = KeyboardRowFit.fit(heights, budgetPx = 500, minRowHeightPx = minRow)

        assertEquals(5, fitted.size)
        assertEquals(500, fitted.sum())
    }

    @Test
    fun neverGoesBelowMinimumRowHeight() {
        val heights = listOf(144, 144, 144, 144, 144)

        val fitted = KeyboardRowFit.fit(heights, budgetPx = 234, minRowHeightPx = minRow)

        // 234 / 720 = 0.325 → 46 px на ряд; минимум 60 px важнее бюджета.
        assertEquals(listOf(60, 60, 60, 60, 60), fitted)
    }

    @Test
    fun reportsScaleOnlyWhenShrinking() {
        assertEquals(1f, KeyboardRowFit.scale(listOf(144, 144), budgetPx = 1036), 0f)
        assertEquals(0.5f, KeyboardRowFit.scale(listOf(144, 144), budgetPx = 144), 0.001f)
    }
}
