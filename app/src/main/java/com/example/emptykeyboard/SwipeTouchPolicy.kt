package com.example.emptykeyboard

/**
 * Решение о свайп-жесте при нескольких касаниях.
 *
 * Свайп-ввод идёт только по одному пальцу. Пока палец ведёт свайп-кандидат,
 * второй палец отменяет его: начатые буквы должны попасть в поле как обычные
 * нажатия, а не собраться в слово.
 */
internal object SwipeTouchPolicy {

    /**
     * Можно ли начинать свайп-жест для этого касания.
     *
     * Свайп начинается только на букве, когда свайп-ввод включён, ввод не
     * заблокирован и на клавиатуре нет других активных пальцев. Так быстрая
     * печать с перекрытием пальцев даёт буквы, а не случайный свайп.
     */
    fun canStartSwipe(
        swipeTypingEnabled: Boolean,
        isLetterKey: Boolean,
        suggestionsBlocked: Boolean,
        otherActivePointers: Int
    ): Boolean =
        swipeTypingEnabled &&
            isLetterKey &&
            !suggestionsBlocked &&
            otherActivePointers == 0

    /**
     * Второй палец отменяет уже начатый свайп-кандидат.
     *
     * Любое дополнительное касание во время активного свайпа делает жест
     * неоднозначным: слово не вставляется, а путь стирается.
     */
    fun shouldCancelSwipeForMultitouch(activeSwipePointers: Int): Boolean =
        activeSwipePointers > 0
}
