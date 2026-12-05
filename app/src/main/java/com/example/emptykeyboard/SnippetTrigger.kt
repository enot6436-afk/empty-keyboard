package com.example.emptykeyboard

/**
 * Триггер сниппета под курсором.
 *
 * Триггер — слово, написанное с «;»: «;адрес». Пробел после него
 * раскрывает сниппет, а кнопка в строке подсказок делает то же самое
 * по нажатию.
 */
internal object SnippetTrigger {

    /**
     * Слово под курсором, если это триггер.
     *
     * Возвращает текст без ведущей «;» либо `null`, если триггера нет.
     * Триггером считается только слово из букв, цифр, «_» и «-».
     */
    fun triggerOf(textBeforeCursor: String): String? {
        if (textBeforeCursor.isEmpty()) return null
        val start = textBeforeCursor.indexOfLast { it.isWhitespace() } + 1
        val token = textBeforeCursor.substring(start)
        if (!token.startsWith(SnippetFiles.PREFIX)) return null
        val trigger = token.substring(SnippetFiles.PREFIX.length)
        if (trigger.isEmpty()) return null
        if (trigger.any { !it.isLetterOrDigit() && it != '_' && it != '-' }) return null
        return trigger
    }

    /** Есть ли среди сниппетов такой триггер. Регистр не важен. */
    fun matches(snippets: List<Snippet>, trigger: String): Snippet? =
        snippets.firstOrNull { it.trigger.equals(trigger, ignoreCase = true) }

    /**
     * Сниппет, который подходит под набранное начало триггера.
     *
     * Точное совпадение важнее частичного, а из частичных берётся самый
     * короткий: «;ад» подходит под «адрес», а не под «адрес работы».
     */
    fun bestMatch(snippets: List<Snippet>, trigger: String): Snippet? {
        val exact = matches(snippets, trigger)
        if (exact != null) return exact
        return snippets
            .filter { it.trigger.startsWith(trigger, ignoreCase = true) }
            .minByOrNull { it.trigger.length }
    }
}
