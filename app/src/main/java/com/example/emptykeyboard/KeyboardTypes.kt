package com.example.emptykeyboard

import android.graphics.drawable.Drawable
import android.widget.Button

/**
 * Роль клавиши: определяет поведение кнопки при нажатии и её оформление.
 */
internal enum class KeyRole { LETTER, DIGIT, SERVICE, SHIFT, ENTER, SPACE, LANG }

/**
 * Стили анимации нажатия, доступные в настройках.
 */
internal object KeyboardAnimationStyles {
    /** Пузырь над буквой + лёгкое уменьшение кнопки. */
    const val POPUP = "popup"

    /** Подсветка: фон keyFillPressed и свечение цветом акцента. */
    const val HIGHLIGHT = "highlight"

    /** Волна: круг от точки касания внутри клавиши. */
    const val WAVE = "wave"

    /** Искры: частицы от точки касания. */
    const val SPARKS = "sparks"

    /** След пальца: линия при движении с затуханием. */
    const val TRAIL = "trail"

    /** Масштаб: клавиша уменьшается и возвращается. */
    const val POP = "pop"

    /** Без анимации: только ввод символа. */
    const val NONE = "none"

    val ALL = listOf(POPUP, HIGHLIGHT, WAVE, SPARKS, TRAIL, POP, NONE)

    /** Стили, у которых в настройках есть интенсивность и цвет. */
    val TUNABLE = listOf(HIGHLIGHT, WAVE, SPARKS, TRAIL, POP)
}

/**
 * Размеры пузыря над буквой.
 */
internal object KeyboardPopupSizes {
    const val SMALL = "small"
    const val MEDIUM = "medium"
    const val LARGE = "large"

    val ALL = listOf(SMALL, MEDIUM, LARGE)
}

/** Ключ настройки со стилем анимации нажатия. */
internal const val PREF_ANIMATION_STYLE = "animation_style"

/** Префикс ключа настройки с интенсивностью эффекта: fx_intensity_<стиль>. */
internal const val PREF_FX_INTENSITY_PREFIX = "fx_intensity_"

/** Префикс ключа настройки с цветом эффекта: fx_color_<стиль>, 0 — акцент темы. */
internal const val PREF_FX_COLOR_PREFIX = "fx_color_"

/** Интенсивность эффекта по умолчанию, проценты. */
internal const val DEFAULT_FX_INTENSITY = 100

/** Ключ настройки интенсивности эффекта для стиля. */
internal fun fxIntensityKey(style: String): String = PREF_FX_INTENSITY_PREFIX + style

/** Ключ настройки цвета эффекта для стиля. */
internal fun fxColorKey(style: String): String = PREF_FX_COLOR_PREFIX + style

/** Ключ настройки с размером пузыря над буквой. */
internal const val PREF_POPUP_SIZE = "popup_size"

/** Ключ настройки: показывать ли нецензурные слова в подсказках. */
internal const val PREF_PROFANITY_SUGGESTIONS = "profanity_suggestions"

/** Ключ настройки: переранжировать ли подсказки нейросетью. */
internal const val PREF_NEURAL_SUGGESTIONS = "neural_suggestions"

/** Ключ настройки: показывать ли подсказки вообще. */
internal const val PREF_SUGGESTIONS_ENABLED = "suggestions_enabled"

/** Ключ настройки: показывать ли капсулу со скопированным текстом. */
internal const val PREF_CLIPBOARD_CAPSULE = "clipboard_capsule"

/** Ключ настройки: сколько секунд показывается капсула скопированного текста. */
internal const val PREF_CLIPBOARD_CAPSULE_SECONDS = "clipboard_capsule_seconds"

/**
 * Ключ настройки: показывать ли капсулу свежего скриншота.
 *
 * По умолчанию включена: скриншоты не покидают устройство; без разрешения
 * на чтение галереи не работает.
 */
internal const val PREF_RECENT_SCREENSHOTS = "recent_screenshots"

/** Ключ настройки: разрешение на галерею уже запрашивалось один раз. */
internal const val PREF_SCREENSHOT_PERMISSION_ASKED = "screenshot_permission_asked"

/**
 * Ключ настройки: скриншоты выключились сами из-за отказа в доступе к
 * галерее, а не потому, что пользователь их выключил.
 */
internal const val PREF_SCREENSHOT_PERMISSION_BLOCKED = "screenshot_permission_blocked"

/** Ключ настройки: старая ошибка с выключением скриншотов уже исправлена. */
internal const val PREF_SCREENSHOT_STATE_REPAIRED = "screenshot_state_repaired"

/** Ключ настройки: сколько секунд показывается капсула свежего скриншота. */
internal const val PREF_SCREENSHOT_CAPSULE_SECONDS = "screenshot_capsule_seconds"

/** Ключ настройки: приватный режим — ничего не запоминаем. */
internal const val PREF_INCOGNITO = "incognito"

/** Ключ настройки: учитывать приложение (чат, заметки, поиск, почта). */
internal const val PREF_APP_CONTEXT = "app_context"

/**
 * Ключ настройки: порог исправления слова по попаданиям пальца.
 *
 * Хранится в десятых долях логарифма вероятности: 20 — это 2.0.
 */
internal const val PREF_TOUCH_THRESHOLD = "touch_correction_threshold"

/** Ключ настройки: писать в лог счётчики касаний клавиатуры. */
internal const val PREF_DEBUG_TOUCH = "debug_touch"

/**
 * Ключ настройки: режим «Отладка синхронности» — время от касания до каждого
 * шага отклика пишется в Log.d("SYNC"), среднее показывается в углу клавиатуры.
 */
internal const val PREF_SYNC_DEBUG = "sync_debug"

/** Ключ настройки: показывать ли в подсказках результат вычисления. */
internal const val PREF_CALCULATOR_ENABLED = "calculator_enabled"

/** Ключ настройки: вводить ли слово свайпом по буквам. */
internal const val PREF_SWIPE_TYPING = "swipe_typing"

/** Ключ настройки: показывать ли след пальца при свайпе. */
internal const val PREF_SWIPE_TRAIL = "swipe_trail"

/** Ключ настройки: как вставлять результат вычисления. */
internal const val PREF_CALCULATOR_FORMAT = "calculator_format"

/** Ключ настройки: клавиша-глобус слева от пробела. */
internal const val PREF_GLOBE_KEY = "globe_key"

/** Ключ настройки: короткое и долгое нажатие Enter меняются местами. */
internal const val PREF_ENTER_SWAP = "enter_swap_actions"

/** Ключ настройки: быстрый свайп по пробелу меняет язык. */
internal const val PREF_SPACE_SWIPE_LANGUAGE = "space_swipe_language"

/** Ключ настройки: сколько раз клавиатура показывалась с подсказкой о свайпе. */
internal const val PREF_SPACE_SWIPE_HINT_SHOWS = "space_swipe_hint_shows"

/** Ключ настройки: символы вариантов на клавишах (подсказка в углу и панель при удержании). */
internal const val PREF_KEY_SYMBOLS = "key_symbols"

/**
 * Ключ настройки: спрятана ли верхняя панель клавиатуры.
 *
 * Спрятанная панель освобождает место: подсказки занимают всю ширину, а
 * клавиши — больше высоты.
 */
internal const val PREF_TOOLBAR_COLLAPSED = "toolbar_collapsed"

/** Ключ настройки: порог долгого нажатия в миллисекундах. */
internal const val PREF_LONG_PRESS_DELAY = "long_press_delay_ms"

/**
 * Ключ настройки: пользователь принял предупреждение о том, что системный
 * распознаватель речи может отправить аудио в интернет.
 *
 * Офлайн-режим это предупреждение не показывает.
 */
internal const val PREF_VOICE_ONLINE_NOTICE_ACCEPTED = "voice_online_notice_accepted"

/**
 * Ключ настройки: стирать ли слова при удержании Backspace.
 *
 * Выключено по умолчанию: удержание стирает по символу, а ускорение и
 * стирание слов включаются только вручную.
 */
internal const val PREF_BACKSPACE_DELETE_WORDS = "backspace_delete_words"

/** Порог долгого нажатия по умолчанию, миллисекунды. */
internal const val DEFAULT_LONG_PRESS_DELAY_MS = 300

/** Ключ настройки темы самого приложения (не клавиатуры). */
internal const val PREF_APP_THEME = "app_theme"

/** Значения настройки темы приложения. */
internal object AppThemeModes {
    const val SYSTEM = "system"
    const val LIGHT = "light"
    const val DARK = "dark"

    val ALL = listOf(SYSTEM, LIGHT, DARK)

    fun normalize(value: String?): String = if (value in ALL) value!! else SYSTEM
}

/** Нижняя граница порога долгого нажатия, миллисекунды. */
internal const val MIN_LONG_PRESS_DELAY_MS = 150

/** Верхняя граница порога долгого нажатия, миллисекунды. */
internal const val MAX_LONG_PRESS_DELAY_MS = 600

/**
 * Формат вставки результата вычисления.
 *
 * `RESULT` — вставляется один результат: «25*4» превращается в «100».
 * `EXPRESSION` — вставляется выражение и результат: «25*4=100».
 */
internal object CalculatorFormats {
    const val RESULT = "result"
    const val EXPRESSION = "expression"

    val ALL = listOf(RESULT, EXPRESSION)
}

/**
 * Описание клавиши, приведённое к внутреннему виду клавиатуры.
 */
internal data class KeySpec(
    val label: String,
    val weight: Float,
    val type: KeyRole,
    val fontSize: Float = 18f,
    val id: String = label,
    val output: String = label,
    val shiftLabel: String = "",
    val longPress: String = "",
    val rowHeight: Float = 48f,
    val backgroundColor: String? = null,
    val textColor: String? = null,
    val shape: KeyShape = KeyShape.ROUNDED,
    val hidden: Boolean = false,
    val action: String = "",
    val rowGap: Float? = null,
    val shapeCustom: Boolean = false
) {
    companion object {
        fun fromModel(model: Key): KeySpec {
            val role = when {
                model.type == KeyType.LETTER -> KeyRole.LETTER
                model.action == KeyActions.SHIFT -> KeyRole.SHIFT
                model.action == KeyActions.SPACE -> KeyRole.SPACE
                model.action == KeyActions.ENTER -> KeyRole.ENTER
                model.action == KeyActions.LANGUAGE -> KeyRole.LANG
                model.type == KeyType.SPECIAL &&
                    model.label.length == 1 &&
                    model.label[0].isDigit() -> KeyRole.DIGIT
                else -> KeyRole.SERVICE
            }
            return KeySpec(
                label = model.label,
                weight = model.weight.coerceAtLeast(0.2f),
                type = role,
                fontSize = model.fontSize,
                id = model.id,
                output = model.output.ifEmpty { model.label },
                shiftLabel = model.shiftLabel,
                longPress = model.longPress,
                rowHeight = model.rowHeight,
                backgroundColor = model.backgroundColor,
                textColor = model.textColor,
                shape = model.shape,
                hidden = model.hidden,
                action = model.action,
                shapeCustom = model.shapeCustom
            )
        }
    }
}

/**
 * Созданная кнопка вместе с её описанием и кэшированными фонами.
 */
internal data class KeyEntry(
    val button: Button,
    val spec: KeySpec,
    var backgroundNormal: Drawable? = null,
    var backgroundPressed: Drawable? = null
)

/**
 * Состояние одного касания: нажатая клавиша, координаты и прогресс жеста.
 * Объект переиспользуется из пула, поэтому все поля изменяемые.
 */
internal class PointerState {
    var pointerId = 0
    lateinit var entry: KeyEntry
    var downRawX = 0f
    var downRawY = 0f
    var downTime = 0L
    var lastMoveX = 0f
    var popupGestureActive = false
    var spaceSwiping = false
    var spaceLanguageSwiped = false
    var longPressTask: LongPressTask? = null
    var pageKeyPressed = false
    var pageKeyLongPressFired = false
    var pressAnimationRunning = false

    /** Идёт свайп-жест: буква ещё не введена, ждём отпускания. */
    var swipeGesture = false

    /** Буква уже введена: свайп-жест больше ничего не вводит. */
    var letterCommitted = false

    fun reset(
        pointerId: Int,
        entry: KeyEntry,
        downRawX: Float,
        downRawY: Float,
        downTime: Long
    ) {
        this.pointerId = pointerId
        this.entry = entry
        this.downRawX = downRawX
        this.downRawY = downRawY
        this.downTime = downTime
        lastMoveX = downRawX
        popupGestureActive = false
        spaceSwiping = false
        spaceLanguageSwiped = false
        longPressTask = null
        pageKeyPressed = false
        pageKeyLongPressFired = false
        pressAnimationRunning = false
        swipeGesture = false
        letterCommitted = false
    }
}

/**
 * Состояние касания по кнопке подсказки.
 */
internal class SuggestionPointerState(
    val pointerId: Int,
    val button: Button,
    val downRawX: Float,
    val downRawY: Float
)
