package com.example.emptykeyboard

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Контраст текста и фона.
 *
 * Считается по формуле WCAG 2.1: у каждого цвета своя относительная яркость,
 * а контраст — отношение яркостей с поправкой на чёрный и белый.
 * Порог 4.5 — тот, ниже которого обычный текст считается нечитаемым.
 *
 * Файл без android-зависимостей: цвета тем и контраст проверяются
 * обычным юнит-тестом на JVM.
 */
internal object Contrast {

    /** Минимальный контраст, при котором текст читается (WCAG AA). */
    const val MIN_RATIO = 4.5

    /** Чёрный — запасной цвет текста на светлом фоне. */
    const val BLACK = 0xFF000000.toInt()

    /** Белый — запасной цвет текста на тёмном фоне. */
    const val WHITE = 0xFFFFFFFF.toInt()

    /** Относительная яркость цвета: от 0 (чёрный) до 1 (белый). */
    fun relativeLuminance(color: Int): Double {
        val red = channel(color shr 16 and 0xFF)
        val green = channel(color shr 8 and 0xFF)
        val blue = channel(color and 0xFF)
        return 0.2126 * red + 0.7152 * green + 0.0722 * blue
    }

    /** Контраст двух цветов: 1 — цвета совпадают, 21 — чёрный на белом. */
    fun contrastRatio(a: Int, b: Int): Double {
        val first = relativeLuminance(a)
        val second = relativeLuminance(b)
        val lighter = max(first, second)
        val darker = min(first, second)
        return (lighter + 0.05) / (darker + 0.05)
    }

    /**
     * Цвет текста на фоне.
     *
     * Если [preferred] не набирает контраста [MIN_RATIO], берётся чёрный
     * или белый — тот, что на этом фоне контрастнее.
     */
    fun readableOn(bg: Int, preferred: Int): Int {
        if (contrastRatio(preferred, bg) >= MIN_RATIO) return preferred
        return if (contrastRatio(BLACK, bg) >= contrastRatio(WHITE, bg)) BLACK else WHITE
    }

    /** Линейная яркость одного канала цвета. */
    private fun channel(value: Int): Double {
        val c = value / 255.0
        return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }
}

/**
 * Пара «фон — текст на нём»: фон темы и цвет, который в этой теме
 * полагается по замыслу. Итоговый цвет текста — [TextSurface.text].
 */
internal data class TextSurface(
    val name: String,
    val background: Int,
    val preferredText: Int
) {
    /** Цвет текста, который гарантированно читается на этом фоне. */
    val text: Int get() = Contrast.readableOn(background, preferredText)
}

/**
 * Все места, где клавиатура рисует текст на фоне.
 *
 * Здесь собраны пары «фон — предпочтительный текст» для каждой темы:
 * строка подсказок, клавиши, пузырь, значки и кнопки панелей.
 * Оформление берёт цвета отсюда, поэтому список и картинка не расходятся.
 */
internal object ThemeSurfaces {

    /** Боковой слот строки подсказок: текст на фоне самой строки. */
    fun suggestionSide(theme: KeyboardTheme) =
        TextSurface("suggestion-side", theme.suggestionBarColor, theme.suggestionTextColor)

    /** Средний слот строки подсказок: текст на акцентном фоне. */
    fun suggestionCenter(theme: KeyboardTheme) =
        TextSurface("suggestion-center", theme.accentColor, theme.serviceTextColor)

    /** Буквенная клавиша. */
    fun letter(theme: KeyboardTheme) =
        TextSurface("letter", theme.letterKeyColor, theme.textColor)

    /** Цифровая клавиша. */
    fun digit(theme: KeyboardTheme) =
        TextSurface("digit", theme.digitKeyColor, theme.textColor)

    /** Служебная клавиша. */
    fun service(theme: KeyboardTheme) =
        TextSurface("service", theme.serviceKeyColor, theme.serviceTextColor)

    /** Shift, когда он не нажат. */
    fun shiftIdle(theme: KeyboardTheme) =
        TextSurface("shift-idle", theme.serviceKeyColor, theme.serviceTextColor)

    /** Shift, когда он нажат: подпись на акцентном фоне. */
    fun shiftActive(theme: KeyboardTheme) =
        TextSurface("shift-active", theme.accentColor, theme.serviceTextColor)

    /** Enter: подпись на акцентном фоне. */
    fun enter(theme: KeyboardTheme) =
        TextSurface("enter", theme.accentColor, theme.textColor)

    /** Пробел: подпись на фоне служебной клавиши. */
    fun space(theme: KeyboardTheme) =
        TextSurface("space", theme.serviceKeyColor, theme.serviceTextColor)

    /** Backspace: подпись на фоне служебной клавиши. */
    fun backspace(theme: KeyboardTheme) =
        TextSurface("backspace", theme.serviceKeyColor, theme.serviceTextColor)

    /** Пузырь над нажатой клавишей. */
    fun popup(theme: KeyboardTheme) =
        TextSurface("popup", theme.serviceKeyColor, theme.textColor)

    /** Меню альтернатив при долгом нажатии. */
    fun altMenu(theme: KeyboardTheme) =
        TextSurface("alt-menu", theme.serviceKeyColor, theme.textColor)

    /** Значок буфера обмена на закрытой кнопке. */
    fun clipboardIcon(theme: KeyboardTheme) =
        TextSurface("clipboard-icon", theme.suggestionBarColor, theme.serviceTextColor)

    /** Значок буфера обмена на открытой кнопке. */
    fun clipboardIconOpen(theme: KeyboardTheme) =
        TextSurface("clipboard-icon-open", theme.accentColor, theme.backgroundColor)

    /** Значок микрофона на закрытой кнопке. */
    fun voiceIcon(theme: KeyboardTheme) =
        TextSurface("voice-icon", theme.suggestionBarColor, theme.serviceTextColor)

    /** Значок микрофона на открытой кнопке. */
    fun voiceIconOpen(theme: KeyboardTheme) =
        TextSurface("voice-icon-open", theme.accentColor, theme.backgroundColor)

    /** Значок эмодзи на закрытой кнопке. */
    fun emojiIcon(theme: KeyboardTheme) =
        TextSurface("emoji-icon", theme.suggestionBarColor, theme.serviceTextColor)

    /** Значок эмодзи на открытой кнопке. */
    fun emojiIconOpen(theme: KeyboardTheme) =
        TextSurface("emoji-icon-open", theme.accentColor, theme.backgroundColor)

    /** Значок перевода на закрытой кнопке. */
    fun translationIcon(theme: KeyboardTheme) =
        TextSurface("translation-icon", theme.suggestionBarColor, theme.serviceTextColor)

    /** Значок перевода на открытой кнопке. */
    fun translationIconOpen(theme: KeyboardTheme) =
        TextSurface("translation-icon-open", theme.accentColor, theme.backgroundColor)

    /** Значок ответа на закрытой кнопке. */
    fun replyIcon(theme: KeyboardTheme) =
        TextSurface("reply-icon", theme.suggestionBarColor, theme.serviceTextColor)

    /** Значок ответа на открытой кнопке. */
    fun replyIconOpen(theme: KeyboardTheme) =
        TextSurface("reply-icon-open", theme.accentColor, theme.backgroundColor)

    /** Значок верхней панели: на фоне строки подсказок. */
    fun toolbarIcon(theme: KeyboardTheme) =
        TextSurface("toolbar-icon", theme.suggestionBarColor, theme.serviceTextColor)

    /** Кнопка остановки записи голоса: акцентный фон. */
    fun voiceStop(theme: KeyboardTheme) =
        TextSurface("voice-stop", theme.accentColor, theme.backgroundColor)

    /** Кнопка «Отменить» в панели перевода: акцентный фон. */
    fun translationUndo(theme: KeyboardTheme) =
        TextSurface("translation-undo", theme.accentColor, theme.backgroundColor)

    /** Элемент списка буфера обмена. */
    fun clipboardItem(theme: KeyboardTheme) =
        TextSurface("clipboard-item", theme.serviceKeyColor, theme.textColor)

    /** Закреплённый элемент списка буфера обмена: акцентный фон. */
    fun clipboardItemPinned(theme: KeyboardTheme) =
        TextSurface("clipboard-item-pinned", theme.accentColor, theme.backgroundColor)

    /** Кнопки в шапке панели буфера обмена. */
    fun clipboardHeader(theme: KeyboardTheme) =
        TextSurface("clipboard-header", theme.serviceKeyColor, theme.serviceTextColor)

    /** Элемент списка языков в панели перевода. */
    fun translationItem(theme: KeyboardTheme) =
        TextSurface("translation-item", theme.serviceKeyColor, theme.textColor)

    /** Подпись в панели записи голоса. */
    fun voiceLabel(theme: KeyboardTheme) =
        TextSurface("voice-label", theme.suggestionBarColor, theme.serviceTextColor)

    /** Все пары темы: их проверяет юнит-тест контраста. */
    fun all(theme: KeyboardTheme): List<TextSurface> = listOf(
        suggestionSide(theme),
        suggestionCenter(theme),
        letter(theme),
        digit(theme),
        service(theme),
        shiftIdle(theme),
        shiftActive(theme),
        enter(theme),
        space(theme),
        backspace(theme),
        popup(theme),
        altMenu(theme),
        clipboardIcon(theme),
        clipboardIconOpen(theme),
        voiceIcon(theme),
        voiceIconOpen(theme),
        translationIcon(theme),
        translationIconOpen(theme),
        replyIcon(theme),
        replyIconOpen(theme),
        toolbarIcon(theme),
        voiceStop(theme),
        translationUndo(theme),
        clipboardItem(theme),
        clipboardItemPinned(theme),
        clipboardHeader(theme),
        translationItem(theme),
        voiceLabel(theme)
    )
}
