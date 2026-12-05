package com.example.emptykeyboard

/**
 * Единые размеры интерфейса приложения.
 *
 * Все экраны и строки берут отступы, радиусы и размеры текста отсюда, чтобы
 * один и тот же элемент выглядел одинаково на главном экране, в разделах
 * настроек, в темах, обоях и редакторе.
 */
internal object UiTokens {

    // Отступы: 4 / 8 / 12 / 16 / 24 dp.
    const val SPACE_XS = 4
    const val SPACE_S = 8
    const val SPACE_M = 12
    const val SPACE_L = 16
    const val SPACE_XL = 24

    // Радиусы: строка, карточка, крупный блок.
    const val RADIUS_ROW = 12
    const val RADIUS_CARD = 20
    const val RADIUS_LARGE = 28

    // Текст.
    const val TEXT_SCREEN_TITLE = 22f
    const val TEXT_GROUP_TITLE = 13f
    const val TEXT_ROW_TITLE = 15f
    const val TEXT_HINT = 13f
    const val TEXT_CARD_TITLE = 15f

    // Нажатия и иконки.
    const val TOUCH_MIN = 48
    const val ROW_MIN_HEIGHT = 56
    const val CARD_MIN_HEIGHT = 128
    const val ICON_ROW = 24
    const val ICON_CARD = 40

    // Общие отступы тела экрана.
    const val SCREEN_PADDING_H = 16
    const val SCREEN_PADDING_TOP = 4
    const val SCREEN_PADDING_BOTTOM = 32

    // Шапка: кнопка «назад» 48dp и горизонтальные поля.
    const val HEADER_HEIGHT = 56
    const val HEADER_PADDING_START = 4
    const val HEADER_PADDING_END = 8

    const val DIVIDER_HEIGHT = 1
}
