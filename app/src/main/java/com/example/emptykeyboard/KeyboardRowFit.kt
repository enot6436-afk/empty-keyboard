package com.example.emptykeyboard

/**
 * Подгонка высот рядов клавиш под отведённое место.
 *
 * Вынесено из [KeyboardViewBuilder] отдельной чистой функцией: правило
 * «ряды не выше бюджета» проверяется юнит-тестом без устройства.
 */
internal object KeyboardRowFit {

    /**
     * Уменьшает высоты рядов пропорционально, если их сумма больше бюджета.
     *
     * @param heights исходные высоты рядов в пикселях;
     * @param budgetPx сколько пикселей есть на все ряды;
     * @param minRowHeightPx нижняя граница высоты ряда.
     */
    fun fit(heights: List<Int>, budgetPx: Int, minRowHeightPx: Int): List<Int> {
        val total = heights.sum()
        if (budgetPx <= 0 || total <= budgetPx || total <= 0) return heights
        val scale = budgetPx.toFloat() / total
        return heights.map {
            (it * scale).toInt().coerceAtLeast(minRowHeightPx)
        }
    }

    /** Коэффициент уменьшения рядов: 1, если уменьшать не нужно. */
    fun scale(heights: List<Int>, budgetPx: Int): Float {
        val total = heights.sum()
        if (budgetPx <= 0 || total <= budgetPx || total <= 0) return 1f
        return budgetPx.toFloat() / total
    }
}
