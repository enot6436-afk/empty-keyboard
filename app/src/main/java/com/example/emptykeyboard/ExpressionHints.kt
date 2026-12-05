package com.example.emptykeyboard

/**
 * Подсказка с результатом вычисления: первая кнопка в строке подсказок.
 *
 * Пользователь набирает «25*4», «15% от 300», «(2+3)^2», «12,5/4» или
 * «5 км в мили» — и первым слотом в строке подсказок появляется результат.
 * Нажатие вставляет его вместо набранного фрагмента.
 *
 * Файл решает одну задачу: найти в конце набранного текста фрагмент, который
 * похож на вычисление, и посчитать его. Сами вычисления делают
 * `ExpressionMath` (арифметика) и `UnitConverter` (единицы) — здесь только
 * поиск фрагмента.
 *
 * Файл не зависит от Android: его считают юнит-тесты на JVM.
 */
internal object ExpressionHints {

    /** Что посчитали. */
    internal enum class Kind { ARITHMETIC, CONVERSION }

    /**
     * Готовая подсказка: что показать на кнопке и что заменить при нажатии.
     */
    internal data class Hint(
        val kind: Kind,
        /** Фрагмент как его набрали. */
        val expression: String,
        /** Результат строкой. */
        val result: String,
        /** Сколько символов занимает фрагмент. */
        val length: Int
    )

    /** Сколько последних символов смотрим: длиннее выражения не бывает. */
    private const val TAIL = 80

    /** Сколько знаков после запятой у результата вычисления. */
    private const val ARITHMETIC_DECIMALS = 6

    /** Сколько знаков после запятой у перевода единиц. */
    private const val CONVERSION_DECIMALS = 4

    /**
     * Ищет вычисление в конце набранного текста.
     *
     * null — если вычисления нет или оно не дописано: «25*» результата ещё
     * не даёт, и показывать нечего.
     */
    fun detect(text: String): Hint? {
        if (text.isBlank()) return null
        // Курсор должен стоять сразу за фрагментом: после пробела подсказка
        // уже не нужна.
        if (text.last().isWhitespace()) return null
        val tail = if (text.length > TAIL) text.substring(text.length - TAIL) else text
        val conversion = UnitConverter.find(tail)
        if (conversion != null) {
            val result = ExpressionMath.format(conversion.converted, CONVERSION_DECIMALS)
            if (result.isEmpty()) return null
            return Hint(
                kind = Kind.CONVERSION,
                expression = tail.substring(conversion.start),
                result = result,
                length = conversion.length
            )
        }
        val arithmetic = ExpressionMath.find(tail)
        if (arithmetic == null || !arithmetic.hasOperator) return null
        val result = ExpressionMath.format(arithmetic.value, ARITHMETIC_DECIMALS)
        if (result.isEmpty()) return null
        return Hint(
            kind = Kind.ARITHMETIC,
            expression = tail.substring(arithmetic.start),
            result = result,
            length = arithmetic.length
        )
    }
}
