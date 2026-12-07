package com.example.emptykeyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Равная ширина буквенных клавиш (BK-67).
 *
 * Эффективная доля клавиши в ряду повторяет расчёт `addModelRow`:
 * `weight * widthScale / sum(weights)`, где `widthScale` ограничен 0.7..1.1.
 * Тест работает только с данными раскладки и не трогает Android Runtime.
 */
class KeyboardLetterWidthTest {

    private val tolerance = 0.001f

    /** Эффективные доли видимых клавиш ряда: клавиша → доля ширины ряда. */
    private fun effectiveFractions(row: KeyRow): List<Pair<Key, Float>> {
        val visible = row.keys.filter { !it.hidden }
        val totalWeight = visible.sumOf { it.weight.toDouble() }.toFloat()
        val scale = row.widthScale.coerceIn(0.7f, 1.1f)
        return visible.map { key -> key to (key.weight * scale / totalWeight) }
    }

    /** Доли только буквенных клавиш по каждому ряду, где есть буквы. */
    private fun letterFractionsByRow(layout: KeyboardLayout): List<Pair<KeyRow, List<Float>>> =
        layout.rows.mapNotNull { row ->
            val letterFractions = effectiveFractions(row)
                .filter { it.first.type == KeyType.LETTER }
                .map { it.second }
            if (letterFractions.isEmpty()) null else row to letterFractions
        }

    private fun assertEveryLetterHasShare(layout: KeyboardLayout, expected: Float) {
        val rows = letterFractionsByRow(layout)
        assertTrue("${layout.id}: нет рядов с буквами", rows.isNotEmpty())
        for ((_, fractions) in rows) {
            for (fraction in fractions) {
                assertEquals(
                    "${layout.id}: буква в ряду имеет долю $fraction вместо $expected",
                    expected,
                    fraction,
                    tolerance
                )
            }
        }
    }

    @Test
    fun russianLettersAllHaveEleventhShare() {
        assertEveryLetterHasShare(KeyboardLayoutDefaults.russian(), expected = 1f / 11f)
    }

    @Test
    fun englishLettersAllHaveTenthShare() {
        assertEveryLetterHasShare(KeyboardLayoutDefaults.english(), expected = 1f / 10f)
    }

    @Test
    fun russianBottomRowHasElevenSharesAndActionsNotWiderThanLetter() {
        val bottom = KeyboardLayoutDefaults.russian().rows.first { row ->
            row.keys.any { !it.hidden && it.action == KeyActions.SHIFT }
        }
        val visible = bottom.keys.filter { !it.hidden }
        val totalWeight = visible.sumOf { it.weight.toDouble() }.toFloat()
        assertEquals("русский нижний ряд должен давать 11 долей", 11f, totalWeight, tolerance)

        val fractions = effectiveFractions(bottom)
        val letterFraction = fractions.first { it.first.type == KeyType.LETTER }.second
        val shiftFraction = fractions.first { it.first.action == KeyActions.SHIFT }.second
        val backspaceFraction = fractions.first { it.first.action == KeyActions.BACKSPACE }.second

        assertTrue(
            "Shift шире буквы: $shiftFraction > $letterFraction",
            shiftFraction <= letterFraction + tolerance
        )
        assertTrue(
            "Backspace шире буквы: $backspaceFraction > $letterFraction",
            backspaceFraction <= letterFraction + tolerance
        )
    }
}
