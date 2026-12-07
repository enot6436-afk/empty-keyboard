package com.example.emptykeyboard

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Правила мультитача для свайп-ввода.
 *
 * Свайп должен принадлежать одному пальцу: второй палец и перекрытие
 * касаний при быстрой печати не должны превращать буквы в слово.
 */
class SwipeTouchPolicyTest {

    @Test
    fun одиночное_касание_буквы_может_начать_свайп() {
        assertTrue(
            SwipeTouchPolicy.canStartSwipe(
                swipeTypingEnabled = true,
                isLetterKey = true,
                suggestionsBlocked = false,
                otherActivePointers = 0
            )
        )
    }

    @Test
    fun второй_палец_не_даёт_начать_свайп() {
        assertFalse(
            SwipeTouchPolicy.canStartSwipe(
                swipeTypingEnabled = true,
                isLetterKey = true,
                suggestionsBlocked = false,
                otherActivePointers = 1
            )
        )
    }

    @Test
    fun свайп_не_начинается_когда_ввод_заблокирован_или_это_не_буква() {
        assertFalse(
            SwipeTouchPolicy.canStartSwipe(
                swipeTypingEnabled = true,
                isLetterKey = false,
                suggestionsBlocked = false,
                otherActivePointers = 0
            )
        )
        assertFalse(
            SwipeTouchPolicy.canStartSwipe(
                swipeTypingEnabled = true,
                isLetterKey = true,
                suggestionsBlocked = true,
                otherActivePointers = 0
            )
        )
        assertFalse(
            SwipeTouchPolicy.canStartSwipe(
                swipeTypingEnabled = false,
                isLetterKey = true,
                suggestionsBlocked = false,
                otherActivePointers = 0
            )
        )
    }

    @Test
    fun активный_свайп_отменяется_вторым_пальцем() {
        assertTrue(SwipeTouchPolicy.shouldCancelSwipeForMultitouch(activeSwipePointers = 1))
        assertTrue(SwipeTouchPolicy.shouldCancelSwipeForMultitouch(activeSwipePointers = 2))
    }

    @Test
    fun без_активного_свайпа_отменять_нечего() {
        assertFalse(SwipeTouchPolicy.shouldCancelSwipeForMultitouch(activeSwipePointers = 0))
    }
}
