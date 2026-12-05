package com.example.emptykeyboard

/**
 * Перевод слова по таблице раскладок: QWERTY ↔ ЙЦУКЕН.
 *
 * Пользователь печатает не в той раскладке: «ghbdtn» вместо «привет» или
 * «руддщ» вместо «hello». Слово переводится по таблице клавиш, и если в
 * словаре другой раскладки есть такое слово, клавиатура предлагает перевод.
 *
 * Таблица — это раскладка ЙЦУКЕН, положенная на QWERTY: `q` стоит там, где
 * `й`, `w` — где `ц`. Перевод идёт в обе стороны: слово из латиницы — в
 * кириллицу и обратно.
 *
 * Букв, у которых нет пары, нет: `ё`, `ж`, `э`, `б`, `ю`, `х` и `ъ` стоят в
 * русской раскладке на клавишах, которых в QWERTY нет, поэтому слово с ними
 * не переводится.
 *
 * Файл не зависит от Android: его считают юнит-тесты на JVM.
 */
internal object LayoutTranslation {

    /**
     * Минимальная длина слова, для которого ищется перевод.
     *
 * Короткие слова переводятся случайно: из двух-трёх букв получается много
     * случайных пар, и половина из них — настоящие слова.
     */
    const val MIN_LENGTH = 3

    /**
     * Готовая подсказка: перевод слова и то, что было набрано.
     */
    internal data class Hint(
        /** Перевод: слово из словаря другой раскладки. */
        val word: String,
        /** Набранное слово, которое перевод заменяет. */
        val original: String,
        /** Частота перевода в словаре другой раскладки. */
        val frequency: Double
    )

    /** Таблица соответствия клавиш: латинская буква → русская. */
    private val TO_RUSSIAN: Map<Char, Char> = mapOf(
        'q' to 'й', 'w' to 'ц', 'e' to 'у', 'r' to 'к', 't' to 'е',
        'y' to 'н', 'u' to 'г', 'i' to 'ш', 'o' to 'щ', 'p' to 'з',
        'a' to 'ф', 's' to 'ы', 'd' to 'в', 'f' to 'а', 'g' to 'п',
        'h' to 'р', 'j' to 'о', 'k' to 'л', 'l' to 'д',
        'z' to 'я', 'x' to 'ч', 'c' to 'с', 'v' to 'м', 'b' to 'и',
        'n' to 'т', 'm' to 'ь'
    )

    /** Обратная таблица: русская буква → латинская. */
    private val TO_LATIN: Map<Char, Char> = TO_RUSSIAN.entries
        .associate { (latin, russian) -> russian to latin }

    /**
     * Переводит слово по таблице раскладок.
     *
     * null — перевода нет: слово слишком короткое, в нём есть цифра, знак
     * или буква без пары в другой раскладке.
     */
    fun translate(word: String): String? {
        if (word.length < MIN_LENGTH) return null
        var allLatin = true
        var allRussian = true
        for (char in word) {
            val lower = char.lowercaseChar()
            if (!TO_RUSSIAN.containsKey(lower)) allLatin = false
            if (!TO_LATIN.containsKey(lower)) allRussian = false
        }
        val table = when {
            allLatin -> TO_RUSSIAN
            allRussian -> TO_LATIN
            else -> return null
        }
        val result = StringBuilder(word.length)
        for (char in word) {
            val mapped = table[char.lowercaseChar()] ?: return null
            result.append(if (char.isUpperCase()) mapped.uppercaseChar() else mapped)
        }
        return result.toString()
    }
}
