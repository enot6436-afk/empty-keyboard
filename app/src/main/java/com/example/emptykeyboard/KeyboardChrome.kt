package com.example.emptykeyboard

/**
 * Высоты верхней части клавиатуры: подсказки, капсулы и панель.
 *
 * В ландшафте верхняя часть должна быть ниже, иначе пяти рядам клавиш
 * остаётся минимум, а окно выходит за бюджет экрана (BK-69). Значения
 * живут в одном месте: строка подсказок и капсула буфера обмена не должны
 * расходиться по высоте, иначе капсула снова раздувает строку.
 */
internal object KeyboardChrome {

    /** Высота строки подсказок, dp. */
    const val SUGGESTION_HEIGHT_DP = 44

    /** Высота строки подсказок в ландшафте, dp. */
    const val SUGGESTION_HEIGHT_LANDSCAPE_DP = 22

    fun suggestionHeightDp(landscape: Boolean): Int =
        if (landscape) SUGGESTION_HEIGHT_LANDSCAPE_DP else SUGGESTION_HEIGHT_DP

    /**
     * Высота капсулы буфера/скриншота.
     *
     * Капсула живёт в строке подсказок и не может быть выше неё: иначе
     * строка растягивается и отнимает место у клавиш.
     */
    fun capsuleHeightDp(landscape: Boolean): Int = suggestionHeightDp(landscape)
}
