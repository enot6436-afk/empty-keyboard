package com.example.emptykeyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Вычисления в строке подсказок: разбор выражения, перевод единиц и
 * поиск фрагмента, который пользователь набирает.
 */
class ExpressionTest {

    private fun value(text: String): Double? = ExpressionMath.evaluate(text)

    private fun close(expected: Double, actual: Double?) {
        assertNotNull("результат не посчитан", actual)
        assertEquals(expected, actual!!, 1e-9)
    }

    // --- арифметика -----------------------------------------------------------

    @Test
    fun simpleProductsAreCounted() {
        close(100.0, value("25*4"))
        close(8.0, value("2+3+3"))
        close(20.0, value("5*2*2"))
    }

    @Test
    fun bracketsChangeTheOrder() {
        close(25.0, value("(2+3)^2"))
        close(7.0, value("1+(2*3)"))
        close(1.0, value("(2+3)-4"))
    }

    @Test
    fun commaIsADecimalSeparator() {
        close(3.125, value("12,5/4"))
        close(2.5, value("12.5/5"))
        close(0.5, value(",5"))
    }

    @Test
    fun percentOfAnotherNumber() {
        close(45.0, value("15% от 300"))
        close(45.0, value("15 % от 300"))
        close(45.0, value("15%of300"))
        close(0.5, value("50%"))
    }

    @Test
    fun percentWithNumberAfterItIsRemainder() {
        close(0.0, value("50 % 2"))
        close(2.0, value("50 % 3"))
    }

    @Test
    fun powersAreRightAssociative() {
        close(512.0, value("2^3^2"))
        close(-4.0, value("-2^2"))
        close(0.5, value("2^-1"))
    }

    @Test
    fun divisionByZeroIsNotAnExpression() {
        assertNull(value("5/0"))
        assertNull(value("10/(3-3)"))
    }

    @Test
    fun wordsAndGarbageAreNotExpressions() {
        assertNull(value("привет"))
        assertNull(value(""))
        assertNull(value("25*4 привет"))
        assertNull(value("(2+3"))
        assertNull(value("2++"))
    }

    @Test
    fun numbersAreFormattedWithoutTailZeros() {
        assertEquals("100", ExpressionMath.format(100.0))
        assertEquals("3.125", ExpressionMath.format(3.125))
        assertEquals("0.5", ExpressionMath.format(0.5))
        assertEquals("0", ExpressionMath.format(-0.0))
    }

    // --- перевод единиц -------------------------------------------------------

    @Test
    fun kilometersAreConvertedToMiles() {
        val match = UnitConverter.find("5 км в мили")
        assertNotNull(match)
        assertEquals(3.1069, match!!.converted, 1e-4)
        assertEquals("5 км в мили", "5 км в мили".substring(match.start))
    }

    @Test
    fun kilogramsAreConvertedToPounds() {
        val match = UnitConverter.find("70 кг в фунты")
        assertNotNull(match)
        assertEquals(154.324, match!!.converted, 1e-3)
    }

    @Test
    fun celsiusIsConvertedToFahrenheit() {
        val match = UnitConverter.find("20 c в f")
        assertNotNull(match)
        assertEquals(68.0, match!!.converted, 1e-9)
    }

    @Test
    fun celsiusLetterIsResolvedByTheTargetUnit() {
        // Одна и та же буква: «c» — это и градус, и секунда.
        assertEquals(68.0, UnitConverter.find("20 c в f")!!.converted, 1e-9)
        assertEquals(1200.0, UnitConverter.find("20 мин в с")!!.converted, 1e-9)
    }

    @Test
    fun unitsOfDifferentKindsAreNotConverted() {
        assertNull(UnitConverter.find("5 кг в мили"))
        assertNull(UnitConverter.find("5 в мили"))
    }

    @Test
    fun conversionNeedsTheWordIn() {
        assertNull(UnitConverter.find("5 км мили"))
        assertNull(UnitConverter.find("5 км в"))
    }

    @Test
    fun conversionIsFoundAfterAnyText() {
        val match = UnitConverter.find("цена 5 км в мили")
        assertNotNull(match)
        assertEquals(5, match!!.start)
        assertEquals("5 км в мили".length, match.length)
    }

    // --- поиск фрагмента ------------------------------------------------------

    @Test
    fun expressionIsFoundAtTheEndOfTheText() {
        val hint = ExpressionHints.detect("цена 25*4")
        assertNotNull(hint)
        assertEquals("25*4", hint!!.expression)
        assertEquals("100", hint.result)
        assertEquals(4, hint.length)
    }

    @Test
    fun unfinishedExpressionGivesNoHint() {
        assertNull(ExpressionHints.detect("25*"))
        assertNull(ExpressionHints.detect("(2+3"))
    }

    @Test
    fun plainNumberIsNotAnExpression() {
        assertNull(ExpressionHints.detect("25"))
        assertNull(ExpressionHints.detect("цена 25"))
    }

    @Test
    fun hintDisappearsAfterSpace() {
        assertNull(ExpressionHints.detect("25*4 "))
    }

    @Test
    fun conversionGivesHint() {
        val hint = ExpressionHints.detect("5 км в мили")
        assertNotNull(hint)
        assertEquals(ExpressionHints.Kind.CONVERSION, hint!!.kind)
        assertEquals("3.1069", hint.result)
        assertEquals("5 км в мили".length, hint.length)
    }

    @Test
    fun arithmeticGivesHint() {
        val hint = ExpressionHints.detect("(2+3)^2")
        assertNotNull(hint)
        assertEquals(ExpressionHints.Kind.ARITHMETIC, hint!!.kind)
        assertEquals("25", hint.result)
        assertEquals("(2+3)^2".length, hint.length)
    }

    @Test
    fun hintLengthCoversTheWholeFragment() {
        val hint = ExpressionHints.detect("15% от 300")
        assertNotNull(hint)
        assertEquals("15% от 300", hint!!.expression)
        assertEquals("45", hint.result)
        assertEquals("15% от 300".length, hint.length)
    }

    @Test
    fun wordsBeforeTheExpressionAreLeftAlone() {
        val hint = ExpressionHints.detect("булочек 12,5/4")
        assertNotNull(hint)
        assertEquals("12,5/4", hint!!.expression)
        assertEquals("3.125", hint.result)
    }

    @Test
    fun ordinaryTextGivesNoHint() {
        assertNull(ExpressionHints.detect("привет мир"))
        assertNull(ExpressionHints.detect(""))
        assertNull(ExpressionHints.detect("встреча в 5"))
    }

    // --- строка подсказок -----------------------------------------------------

    @Test
    fun resultStandsInTheFirstSlot() {
        val hint = ExpressionHints.detect("25*4")
        assertNotNull(hint)
        val slots = applyExpressionHint(emptyList(), hint)
        assertEquals(3, slots.size)
        assertEquals("100", slots[0].word)
        assertEquals("100", slots[0].label)
        assertEquals(SuggestionAction.INSERT_RESULT, slots[0].action)
        assertEquals("25*4", slots[0].original)
        assertEquals(4, slots[0].spanLength)
    }

    @Test
    fun withoutExpressionSlotsStayAsTheyWere() {
        val slots = listOf(
            PipelineSlot("а", "а", SuggestionAction.REPLACE_CURRENT, "", false, 1.0),
            PipelineSlot("б", "б", SuggestionAction.REPLACE_CURRENT, "", false, 1.0),
            PipelineSlot("в", "в", SuggestionAction.REPLACE_CURRENT, "", false, 1.0)
        )
        assertEquals(slots, applyExpressionHint(slots, null))
    }

    @Test
    fun otherSlotsSurviveTheExpression() {
        val slots = listOf(
            PipelineSlot("а", "а", SuggestionAction.REPLACE_CURRENT, "", false, 1.0),
            PipelineSlot("б", "б", SuggestionAction.REPLACE_CURRENT, "", false, 1.0),
            PipelineSlot("в", "в", SuggestionAction.REPLACE_CURRENT, "", false, 1.0)
        )
        val hint = ExpressionHints.detect("7*6")
        val result = applyExpressionHint(slots, hint)
        assertEquals("42", result[0].word)
        assertEquals("б", result[1].word)
        assertEquals("в", result[2].word)
    }
}
